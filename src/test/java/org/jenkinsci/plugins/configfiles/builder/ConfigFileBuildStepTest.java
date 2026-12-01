package org.jenkinsci.plugins.configfiles.builder;

import static org.junit.jupiter.api.Assertions.assertTrue;

import com.cloudbees.plugins.credentials.CredentialsScope;
import com.cloudbees.plugins.credentials.SystemCredentialsProvider;
import hudson.model.Cause.UserIdCause;
import hudson.model.FreeStyleBuild;
import hudson.model.FreeStyleProject;
import hudson.model.Result;
import hudson.util.Secret;
import java.io.File;
import java.util.Collections;
import java.util.List;
import org.jenkinsci.plugins.configfiles.AllowSecrets;
import org.jenkinsci.plugins.configfiles.GlobalConfigFiles;
import org.jenkinsci.plugins.configfiles.buildwrapper.ManagedFile;
import org.jenkinsci.plugins.configfiles.custom.CustomConfig;
import org.jenkinsci.plugins.configfiles.custom.security.CustomizedCredentialMapping;
import org.jenkinsci.plugins.plaincredentials.impl.StringCredentialsImpl;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.jvnet.hudson.test.Issue;
import org.jvnet.hudson.test.JenkinsRule;
import org.jvnet.hudson.test.junit.jupiter.WithJenkins;

@WithJenkins
public class ConfigFileBuildStepTest {

    @TempDir
    public static File folder;

    @Test
    @Issue("SECURITY-3809")
    void buildStepFailsWhenConfigFileInjectsSecrets(JenkinsRule r) throws Exception {
        SystemCredentialsProvider.getInstance()
                .getCredentials()
                .add(new StringCredentialsImpl(CredentialsScope.GLOBAL, "creds", "desc", Secret.fromString("s3cr3t")));

        GlobalConfigFiles.get()
                .save(new CustomConfig(
                        "my-id",
                        "my-name",
                        "my-comment",
                        "${thecred}",
                        List.of(new CustomizedCredentialMapping("thecred", "creds"))));

        final FreeStyleProject p = r.createFreeStyleProject("free");

        String targetPath = new File(folder, "secret-config.txt").getAbsolutePath();
        final ManagedFile mCustom = new ManagedFile("my-id", targetPath, null, true);
        p.getBuildersList().add(new ConfigFileBuildStep(Collections.singletonList(mCustom)));

        FreeStyleBuild build = p.scheduleBuild2(0, new UserIdCause()).get();
        r.assertBuildStatus(Result.FAILURE, build);
        r.assertLogContains("ERROR: This build step cannot mask credentials in the console output", build);
        r.assertLogContains("Use the 'Provide Configuration files' option in the Build Environment section instead", build);
        r.assertLogNotContains("s3cr3t", build);

        // Verify the file was not created
        File targetFile = new File(targetPath);
        assertTrue(!targetFile.exists(), "Config file should not have been created");
    }

    @Test
    @Issue("SECURITY-3809")
    void buildStepSucceedsWhenConfigFileDoesNotInjectSecrets(JenkinsRule r) throws Exception {
        GlobalConfigFiles.get()
                .save(new CustomConfig(
                        "safe-id",
                        "safe-name",
                        "safe-comment",
                        "some plain text content",
                        Collections.emptyList()));

        final FreeStyleProject p = r.createFreeStyleProject("free");

        String targetPath = new File(folder, "safe-config.txt").getAbsolutePath();
        final ManagedFile mCustom = new ManagedFile("safe-id", targetPath, null, true);
        p.getBuildersList().add(new ConfigFileBuildStep(Collections.singletonList(mCustom)));

        FreeStyleBuild build = r.assertBuildStatus(
                Result.SUCCESS, p.scheduleBuild2(0, new UserIdCause()).get());
        r.assertLogNotContains("ERROR:", build);

        // Verify the file was created
        File targetFile = new File(targetPath);
        assertTrue(targetFile.exists(), "Config file should have been created");
    }

    @Test
    @Issue("SECURITY-3809")
    void escapeHatchAllowsSecrets(JenkinsRule r) throws Exception {
        System.setProperty(AllowSecrets.PROPERTY, "true");
        try {
            SystemCredentialsProvider.getInstance()
                    .getCredentials()
                    .add(new StringCredentialsImpl(CredentialsScope.GLOBAL, "creds", "desc", Secret.fromString("s3cr3t")));

            GlobalConfigFiles.get()
                    .save(new CustomConfig(
                            "escape-id",
                            "escape-name",
                            "escape-comment",
                            "${thecred}",
                            List.of(new CustomizedCredentialMapping("thecred", "creds"))));

            final FreeStyleProject p = r.createFreeStyleProject("free");

            String targetPath = new File(folder, "escape-config.txt").getAbsolutePath();
            final ManagedFile mCustom = new ManagedFile("escape-id", targetPath, null, true);
            p.getBuildersList().add(new ConfigFileBuildStep(Collections.singletonList(mCustom)));

            FreeStyleBuild build = r.assertBuildStatus(
                    Result.SUCCESS, p.scheduleBuild2(0, new UserIdCause()).get());
            r.assertLogNotContains("ERROR:", build);

            // Verify the file was created (but note: secret is NOT masked)
            File targetFile = new File(targetPath);
            assertTrue(targetFile.exists(), "Config file should have been created with escape hatch");
        } finally {
            // Must be cleared, or the flag leaks into sibling tests sharing this JVM.
            System.clearProperty(AllowSecrets.PROPERTY);
        }
    }
}
