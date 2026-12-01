package org.jenkinsci.plugins.configfiles.maven.job;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.cloudbees.plugins.credentials.CredentialsProvider;
import com.cloudbees.plugins.credentials.CredentialsScope;
import com.cloudbees.plugins.credentials.CredentialsStore;
import com.cloudbees.plugins.credentials.domains.Domain;
import com.cloudbees.plugins.credentials.impl.UsernamePasswordCredentialsImpl;
import hudson.FilePath;
import hudson.Launcher;
import hudson.matrix.AxisList;
import hudson.matrix.MatrixBuild;
import hudson.matrix.MatrixProject;
import hudson.matrix.MatrixRun;
import hudson.matrix.TextAxis;
import hudson.model.AbstractBuild;
import hudson.model.BuildListener;
import hudson.model.Cause.UserIdCause;
import hudson.model.FreeStyleBuild;
import hudson.model.FreeStyleProject;
import hudson.model.Result;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.logging.Level;
import java.util.logging.LogRecord;
import jenkins.mvn.GlobalSettingsProvider;
import jenkins.mvn.SettingsProvider;
import org.jenkinsci.plugins.configfiles.AllowSecrets;
import org.jenkinsci.plugins.configfiles.GlobalConfigFiles;
import org.jenkinsci.plugins.configfiles.maven.GlobalMavenSettingsConfig;
import org.jenkinsci.plugins.configfiles.maven.MavenSettingsConfig;
import org.jenkinsci.plugins.configfiles.maven.security.ServerCredentialMapping;
import org.junit.jupiter.api.Test;
import org.jvnet.hudson.test.Issue;
import org.jvnet.hudson.test.JenkinsRule;
import org.jvnet.hudson.test.LogRecorder;
import org.jvnet.hudson.test.TestBuilder;
import org.jvnet.hudson.test.junit.jupiter.WithJenkins;

/**
 * SECURITY-3809: a job type whose console output this plugin cannot mask must not be handed a settings
 * file with credentials substituted into it.
 * <p>
 * These tests drive {@link SettingsProvider#getSettingsRemotePath} from a build step, which is exactly
 * how core's {@code hudson.tasks.Maven} reaches the provider - so they cover the reported attack path
 * without needing a Maven installation.
 */
@WithJenkins
class MvnSettingsSecurity3809Test {

    private static final String PASSWORD = "s3cr3t-poc2";
    private static final String USERNAME = "poc2user";
    private static final String NOT_MASKED = "cannot mask them in the console output";

    @Test
    @Issue("SECURITY-3809")
    void freestyleMavenStepFails(JenkinsRule r) throws Exception {
        MavenSettingsConfig config = secretInjectingSettings(r);
        FreeStyleProject p = r.createFreeStyleProject("free");
        p.getBuildersList().add(new SupplySettingsBuilder(new MvnSettingsProvider(config.id)));

        FreeStyleBuild build = p.scheduleBuild2(0, new UserIdCause()).get();

        r.assertBuildStatus(Result.FAILURE, build);
        r.assertLogContains(NOT_MASKED, build);
        r.assertLogNotContains(PASSWORD, build);
        assertNoSettingsFileLeftBehind(build, "settings*.xml");
    }

    @Test
    @Issue("SECURITY-3809")
    void freestyleMavenStepFailsForGlobalSettings(JenkinsRule r) throws Exception {
        GlobalMavenSettingsConfig config = secretInjectingGlobalSettings(r);
        FreeStyleProject p = r.createFreeStyleProject("free");
        p.getBuildersList().add(new SupplyGlobalSettingsBuilder(new MvnGlobalSettingsProvider(config.id)));

        FreeStyleBuild build = p.scheduleBuild2(0, new UserIdCause()).get();

        r.assertBuildStatus(Result.FAILURE, build);
        r.assertLogContains(NOT_MASKED, build);
        r.assertLogNotContains(PASSWORD, build);
        assertNoSettingsFileLeftBehind(build, "global-settings*.xml");
    }

    @Test
    @Issue("SECURITY-3809")
    void matrixMavenStepFails(JenkinsRule r) throws Exception {
        MavenSettingsConfig config = secretInjectingSettings(r);
        MatrixProject p = r.createProject(MatrixProject.class, "matrix");
        p.setAxes(new AxisList(new TextAxis("os", "linux")));
        p.getBuildersList().add(new SupplySettingsBuilder(new MvnSettingsProvider(config.id)));

        MatrixBuild build = p.scheduleBuild2(0, new UserIdCause()).get();
        r.assertBuildStatus(Result.FAILURE, build);

        List<MatrixRun> runs = build.getExactRuns();
        assertEquals(1, runs.size(), "one axis value means one run");
        MatrixRun run = runs.get(0);
        r.assertBuildStatus(Result.FAILURE, run);
        r.assertLogContains(NOT_MASKED, run);
        r.assertLogNotContains(PASSWORD, run);
    }

    @Test
    @Issue("SECURITY-3809")
    void matrixMavenStepFailsForGlobalSettings(JenkinsRule r) throws Exception {
        GlobalMavenSettingsConfig config = secretInjectingGlobalSettings(r);
        MatrixProject p = r.createProject(MatrixProject.class, "matrix");
        p.setAxes(new AxisList(new TextAxis("os", "linux")));
        p.getBuildersList().add(new SupplyGlobalSettingsBuilder(new MvnGlobalSettingsProvider(config.id)));

        MatrixBuild build = p.scheduleBuild2(0, new UserIdCause()).get();
        r.assertBuildStatus(Result.FAILURE, build);

        List<MatrixRun> runs = build.getExactRuns();
        assertEquals(1, runs.size(), "one axis value means one run");
        MatrixRun run = runs.get(0);
        r.assertBuildStatus(Result.FAILURE, run);
        r.assertLogContains(NOT_MASKED, run);
        r.assertLogNotContains(PASSWORD, run);
    }

    @Test
    @Issue("SECURITY-3809")
    void escapeHatchAllowsGlobalSettingsProvisioning(JenkinsRule r) throws Exception {
        GlobalMavenSettingsConfig config = secretInjectingGlobalSettings(r);
        FreeStyleProject p = r.createFreeStyleProject("free");
        p.getBuildersList().add(new SupplyGlobalSettingsBuilder(new MvnGlobalSettingsProvider(config.id)));

        try (LogRecorder recorder =
                new LogRecorder().record(MvnGlobalSettingsProvider.class, Level.WARNING).capture(10)) {
            System.setProperty(AllowSecrets.PROPERTY, "true");
            FreeStyleBuild build = r.assertBuildStatus(
                    Result.SUCCESS, p.scheduleBuild2(0, new UserIdCause()).get());
            r.assertLogNotContains(NOT_MASKED, build);

            assertEquals(1, recorder.getRecords().size(), "the suppressed failure must be audited");
            LogRecord record = recorder.getRecords().get(0);
            assertEquals(Level.WARNING, record.getLevel());
            assertTrue(
                    record.getMessage().contains(MavenSettingsSecretGuard.ESCAPE_HATCH_WARNING),
                    record.getMessage());
            assertTrue(Arrays.toString(record.getParameters()).contains("free"));
        } finally {
            System.clearProperty(AllowSecrets.PROPERTY);
        }
    }

    @Test
    @Issue("SECURITY-3809")
    void secretFreeSettingsStillWork(JenkinsRule r) throws Exception {
        MavenSettingsConfig config = settingsWithoutCredentials(r);
        FreeStyleProject p = r.createFreeStyleProject("free");
        p.getBuildersList().add(new SupplySettingsBuilder(new MvnSettingsProvider(config.id)));

        FreeStyleBuild build = r.assertBuildStatus(
                Result.SUCCESS, p.scheduleBuild2(0, new UserIdCause()).get());
        r.assertLogNotContains(NOT_MASKED, build);
    }

    @Test
    @Issue("SECURITY-3809")
    void escapeHatchAllowsFreestyleProvisioning(JenkinsRule r) throws Exception {
        MavenSettingsConfig config = secretInjectingSettings(r);
        FreeStyleProject p = r.createFreeStyleProject("free");
        p.getBuildersList().add(new SupplySettingsBuilder(new MvnSettingsProvider(config.id)));

        System.setProperty(AllowSecrets.PROPERTY, "true");
        try {
            FreeStyleBuild build = r.assertBuildStatus(
                    Result.SUCCESS, p.scheduleBuild2(0, new UserIdCause()).get());
            r.assertLogNotContains(NOT_MASKED, build);
        } finally {
            System.clearProperty(AllowSecrets.PROPERTY);
        }
    }

    @Test
    @Issue("SECURITY-3809")
    void theHatchUnlocksGlobalSettingsToo(JenkinsRule r) throws Exception {
        GlobalMavenSettingsConfig config = secretInjectingGlobalSettings(r);
        FreeStyleProject p = r.createFreeStyleProject("free");
        p.getBuildersList().add(new SupplyGlobalSettingsBuilder(new MvnGlobalSettingsProvider(config.id)));

        System.setProperty(AllowSecrets.PROPERTY, "true");
        try {
            // One property, so opting out for the build step also opts out here. Documented as intended,
            // not stumbled into: see AllowSecrets.
            FreeStyleBuild build = r.assertBuildStatus(
                    Result.SUCCESS, p.scheduleBuild2(0, new UserIdCause()).get());
            r.assertLogNotContains(NOT_MASKED, build);
        } finally {
            System.clearProperty(AllowSecrets.PROPERTY);
        }
    }

    private static void assertNoSettingsFileLeftBehind(AbstractBuild<?, ?> build, String glob) throws Exception {
        FilePath workspace = build.getWorkspace();
        assertNotNull(workspace, "workspace must exist, or this assertion proves nothing");
        assertTrue(workspace.exists(), "workspace must exist, or this assertion proves nothing");
        FilePath[] found = workspace.list(glob);
        assertEquals(0, found.length, "no settings file should be left behind: " + List.of(found));
    }

    private MavenSettingsConfig secretInjectingSettings(JenkinsRule r) throws Exception {
        CredentialsStore store =
                CredentialsProvider.lookupStores(r.getInstance()).iterator().next();
        UsernamePasswordCredentialsImpl credentials = new UsernamePasswordCredentialsImpl(
                CredentialsScope.GLOBAL, "poc2credid", "dummy desc", USERNAME, PASSWORD);
        credentials.setUsernameSecret(true);
        store.addCredentials(Domain.global(), credentials);

        List<ServerCredentialMapping> mappings = new ArrayList<>();
        mappings.add(new ServerCredentialMapping("myserver", "poc2credid"));

        MavenSettingsConfig config = new MavenSettingsConfig(
                "poc2-settings", "poc2-settings", "", "<settings/>", MavenSettingsConfig.isReplaceAllDefault, mappings);
        GlobalConfigFiles.get().save(config);
        return config;
    }

    private GlobalMavenSettingsConfig secretInjectingGlobalSettings(JenkinsRule r) throws Exception {
        CredentialsStore store =
                CredentialsProvider.lookupStores(r.getInstance()).iterator().next();
        UsernamePasswordCredentialsImpl credentials = new UsernamePasswordCredentialsImpl(
                CredentialsScope.GLOBAL, "poc2globalcredid", "dummy desc", USERNAME, PASSWORD);
        credentials.setUsernameSecret(true);
        store.addCredentials(Domain.global(), credentials);

        List<ServerCredentialMapping> mappings = new ArrayList<>();
        mappings.add(new ServerCredentialMapping("someserver", "poc2globalcredid"));

        GlobalMavenSettingsConfig config = new GlobalMavenSettingsConfig(
                "poc2-global",
                "poc2-global",
                "",
                "<settings/>",
                GlobalMavenSettingsConfig.isReplaceAllDefault,
                mappings);
        GlobalConfigFiles.get().save(config);
        return config;
    }

    private MavenSettingsConfig settingsWithoutCredentials(JenkinsRule r) throws Exception {
        MavenSettingsConfig config = new MavenSettingsConfig(
                "clean-settings",
                "clean-settings",
                "",
                "<settings/>",
                MavenSettingsConfig.isReplaceAllDefault,
                new ArrayList<>());
        GlobalConfigFiles.get().save(config);
        return config;
    }

    /**
     * Calls the settings provider the same way core's {@code hudson.tasks.Maven} step does.
     */
    private static final class SupplySettingsBuilder extends TestBuilder {
        private final SettingsProvider provider;

        SupplySettingsBuilder(SettingsProvider provider) {
            this.provider = provider;
        }

        @Override
        public boolean perform(AbstractBuild<?, ?> build, Launcher launcher, BuildListener listener)
                throws InterruptedException, IOException {
            SettingsProvider.getSettingsRemotePath(provider, build, listener);
            return true;
        }
    }

    private static final class SupplyGlobalSettingsBuilder extends TestBuilder {
        private final GlobalSettingsProvider provider;

        SupplyGlobalSettingsBuilder(GlobalSettingsProvider provider) {
            this.provider = provider;
        }

        @Override
        public boolean perform(AbstractBuild<?, ?> build, Launcher launcher, BuildListener listener)
                throws InterruptedException, IOException {
            GlobalSettingsProvider.getSettingsRemotePath(provider, build, listener);
            return true;
        }
    }
}
