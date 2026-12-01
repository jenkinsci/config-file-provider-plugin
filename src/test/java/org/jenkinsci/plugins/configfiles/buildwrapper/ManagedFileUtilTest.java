package org.jenkinsci.plugins.configfiles.buildwrapper;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.cloudbees.plugins.credentials.CredentialsScope;
import com.cloudbees.plugins.credentials.SystemCredentialsProvider;
import hudson.model.FreeStyleBuild;
import hudson.model.FreeStyleProject;
import hudson.util.Secret;
import java.util.List;
import java.util.Map;
import org.jenkinsci.plugins.configfiles.GlobalConfigFiles;
import org.jenkinsci.plugins.configfiles.custom.CustomConfig;
import org.jenkinsci.plugins.configfiles.custom.security.CustomizedCredentialMapping;
import org.jenkinsci.plugins.plaincredentials.impl.StringCredentialsImpl;
import org.junit.jupiter.api.Test;
import org.jvnet.hudson.test.Issue;
import org.jvnet.hudson.test.JenkinsRule;
import org.jvnet.hudson.test.junit.jupiter.WithJenkins;

@WithJenkins
class ManagedFileUtilTest {

    @Test
    @Issue("SECURITY-3809")
    void secretsByFileNamesOnlyTheOffendersInInputOrder(JenkinsRule r) throws Exception {
        SystemCredentialsProvider.getInstance()
                .getCredentials()
                .add(new StringCredentialsImpl(CredentialsScope.GLOBAL, "creds", "desc", Secret.fromString("s3cr3t")));

        GlobalConfigFiles.get().save(new CustomConfig("clean-id", "clean", "", "nothing here", List.of()));
        GlobalConfigFiles.get()
                .save(new CustomConfig(
                        "secret-a", "secret-a", "", "${thecred}", List.of(new CustomizedCredentialMapping("thecred", "creds"))));
        GlobalConfigFiles.get()
                .save(new CustomConfig(
                        "secret-b", "secret-b", "", "${thecred}", List.of(new CustomizedCredentialMapping("thecred", "creds"))));

        FreeStyleProject p = r.createFreeStyleProject("free");
        FreeStyleBuild build = r.buildAndAssertSuccess(p);

        // Deliberately interleaved, so "input order" is distinguishable from "sorted".
        List<ManagedFile> files = List.of(
                new ManagedFile("secret-b"), new ManagedFile("clean-id"), new ManagedFile("secret-a"));

        Map<String, List<String>> byFile = ManagedFileUtil.secretsByFile(files, build);

        assertEquals(List.of("secret-b", "secret-a"), List.copyOf(byFile.keySet()), "offenders only, input order");
        assertEquals(List.of("s3cr3t"), byFile.get("secret-a"));
        assertEquals(List.of("s3cr3t"), byFile.get("secret-b"));

        // The flattened view stays consistent with the per-file one.
        assertEquals(List.of("s3cr3t", "s3cr3t"), ManagedFileUtil.secretsForMasking(files, build));

        assertTrue(ManagedFileUtil.secretsByFile(List.of(), build).isEmpty(), "empty input yields empty map");
        assertTrue(
                ManagedFileUtil.secretsByFile(List.of(new ManagedFile("clean-id")), build).isEmpty(),
                "a clean file must be absent, not present with an empty list");
    }
}
