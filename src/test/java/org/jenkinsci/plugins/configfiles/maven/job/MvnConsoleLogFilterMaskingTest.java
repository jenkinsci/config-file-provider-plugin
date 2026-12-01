package org.jenkinsci.plugins.configfiles.maven.job;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.cloudbees.plugins.credentials.CredentialsProvider;
import com.cloudbees.plugins.credentials.CredentialsScope;
import com.cloudbees.plugins.credentials.CredentialsStore;
import com.cloudbees.plugins.credentials.domains.Domain;
import com.cloudbees.plugins.credentials.impl.UsernamePasswordCredentialsImpl;
import hudson.maven.MavenBuild;
import hudson.maven.MavenModule;
import hudson.maven.MavenModuleSet;
import hudson.maven.MavenModuleSetBuild;
import hudson.model.Cause.UserIdCause;
import hudson.model.FreeStyleBuild;
import hudson.model.FreeStyleProject;
import hudson.model.Result;
import java.io.ByteArrayOutputStream;
import java.io.OutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.jenkinsci.plugins.configfiles.GlobalConfigFiles;
import org.jenkinsci.plugins.configfiles.maven.MavenSettingsConfig;
import org.jenkinsci.plugins.configfiles.maven.security.ServerCredentialMapping;
import org.junit.jupiter.api.Test;
import org.jvnet.hudson.test.ExtractResourceSCM;
import org.jvnet.hudson.test.Issue;
import org.jvnet.hudson.test.JenkinsRule;
import org.jvnet.hudson.test.ToolInstallations;
import org.jvnet.hudson.test.junit.jupiter.WithJenkins;

/**
 * Verifies that the console log filter really is wired to the job predicate, including for the per-module
 * builds of a maven job - whose logs were not masked before SECURITY-3809, because a module's parent is a
 * {@code MavenModule} rather than the {@code MavenModuleSet} the old check looked for.
 */
@WithJenkins
class MvnConsoleLogFilterMaskingTest {

    private static final String PASSWORD = "s3cr3t-module";

    @Test
    @Issue("SECURITY-3809")
    void moduleAndModuleSetLogsAreMasked(JenkinsRule j) throws Exception {
        MavenSettingsConfig config = secretInjectingSettings(j);

        MavenModuleSet p = j.createProject(MavenModuleSet.class, "mvn-job");
        p.setMaven(ToolInstallations.configureMaven35().getName());
        p.setScm(new ExtractResourceSCM(getClass().getResource("/maven3-project.zip")));
        p.setGoals("initialize");
        p.setSettings(new MvnSettingsProvider(config.id));

        MavenModuleSetBuild build = j.assertBuildStatus(
                Result.SUCCESS, p.scheduleBuild2(0, new UserIdCause()).get());

        // The module set build: masked before this change, and must stay masked.
        assertMasks(build);
        assertTrue(MvnConsoleLogFilter.willMaskConsole(p), "MavenModuleSet");

        // The per-module builds: the gap this change closes.
        Map<MavenModule, MavenBuild> moduleBuilds = build.getModuleLastBuilds();
        assertFalse(moduleBuilds.isEmpty(), "the fixture project must produce at least one module build");
        for (Map.Entry<MavenModule, MavenBuild> entry : moduleBuilds.entrySet()) {
            assertTrue(MvnConsoleLogFilter.willMaskConsole(entry.getKey()), "MavenModule " + entry.getKey());
            assertSame(
                    p,
                    MvnConsoleLogFilter.owningMavenModuleSet(entry.getKey()),
                    "a module must resolve to its own module set");
            assertMasks(entry.getValue());
        }

        // A freestyle build is not masked, and must be handed back its own stream untouched.
        FreeStyleProject free = j.createFreeStyleProject("free");
        FreeStyleBuild freeBuild = j.buildAndAssertSuccess(free);
        ByteArrayOutputStream sink = new ByteArrayOutputStream();
        assertSame(sink, new MvnConsoleLogFilter().decorateLogger(freeBuild, sink));
    }

    /**
     * Writes the credential through the decorated stream and checks what comes out the other side. This is
     * the observable form of "masking is installed" - a non-identity check would pass for any wrapper.
     */
    private static void assertMasks(hudson.model.Run<?, ?> run) throws Exception {
        ByteArrayOutputStream sink = new ByteArrayOutputStream();
        OutputStream decorated = new MvnConsoleLogFilter().decorateLogger(run, sink);
        try (PrintStream ps = new PrintStream(decorated, true, StandardCharsets.UTF_8)) {
            ps.println("password is " + PASSWORD);
        }
        String written = sink.toString(StandardCharsets.UTF_8);
        assertFalse(written.contains(PASSWORD), "secret must not survive the filter for " + run + ": " + written);
        assertTrue(written.contains("****"), "secret must be replaced with a mask for " + run + ": " + written);
    }

    private MavenSettingsConfig secretInjectingSettings(JenkinsRule j) throws Exception {
        CredentialsStore store =
                CredentialsProvider.lookupStores(j.getInstance()).iterator().next();
        UsernamePasswordCredentialsImpl credentials = new UsernamePasswordCredentialsImpl(
                CredentialsScope.GLOBAL, "modulecredid", "dummy desc", "moduleuser", PASSWORD);
        credentials.setUsernameSecret(true);
        store.addCredentials(Domain.global(), credentials);

        List<ServerCredentialMapping> mappings = new ArrayList<>();
        mappings.add(new ServerCredentialMapping("myserver", "modulecredid"));

        MavenSettingsConfig config = new MavenSettingsConfig(
                "module-settings",
                "module-settings",
                "",
                "<settings/>",
                MavenSettingsConfig.isReplaceAllDefault,
                mappings);
        GlobalConfigFiles.get().save(config);
        return config;
    }

    @Test
    @Issue("SECURITY-3809")
    void moduleWithoutMavenParentIsNotMasked(JenkinsRule j) throws Exception {
        // Sanity check on the negative direction of the predicate for non-maven job types, alongside the
        // MavenModule rows above.
        assertEquals(null, MvnConsoleLogFilter.owningMavenModuleSet(j.createFreeStyleProject("free")));
    }
}
