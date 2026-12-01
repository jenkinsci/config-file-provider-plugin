package org.jenkinsci.plugins.configfiles.maven.job;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import hudson.maven.MavenModuleSet;
import org.jenkinsci.plugins.configfiles.AllowSecrets;
import hudson.model.FreeStyleProject;
import hudson.model.Job;
import hudson.model.TaskListener;
import hudson.util.StreamTaskListener;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.List;
import java.util.logging.Level;
import java.util.logging.LogRecord;
import java.util.logging.Logger;
import org.junit.jupiter.api.Test;
import org.jvnet.hudson.test.Issue;
import org.jvnet.hudson.test.JenkinsRule;
import org.jvnet.hudson.test.LogRecorder;
import org.jvnet.hudson.test.junit.jupiter.WithJenkins;

/**
 * Tests for the SECURITY-3809 fail-fast guard. These drive the guard directly rather than through a
 * build, which is what lets every job shape be covered without a Maven installation.
 */
@WithJenkins
class MavenSettingsSecretGuardTest {

    private static final List<String> SECRETS = List.of("s3cr3t");
    private static final String PROP = AllowSecrets.PROPERTY;
    private static final Logger LOGGER = Logger.getLogger(MvnSettingsProvider.class.getName());

    private ByteArrayOutputStream log;

    private void guard(Job<?, ?> job, String configId) {
        log = new ByteArrayOutputStream();
        TaskListener listener = new StreamTaskListener(log, StandardCharsets.UTF_8);
        MavenSettingsSecretGuard.failIfSecretsCannotBeMasked(
                job,
                MvnConsoleLogFilter.Slot.SETTINGS,
                SECRETS,
                "my-settings",
                configId,
                LOGGER,
                listener);
    }

    private String logText() {
        return log.toString(StandardCharsets.UTF_8);
    }

    @Test
    @Issue("SECURITY-3809")
    void mavenJobIsNotBlocked(JenkinsRule r) throws Exception {
        MavenModuleSet mavenJob = r.createProject(MavenModuleSet.class, "mvn-job");
        mavenJob.setSettings(new MvnSettingsProvider("cfg-1"));

        // The job's own provider references the config being provisioned, so MvnConsoleLogFilter masks it.
        assertDoesNotThrow(() -> guard(mavenJob, "cfg-1"));

        // Masking is per config, not per job type: a build step pointing at some other secret-injecting
        // config in the same maven job is not covered by the filter, so it must fail.
        IllegalStateException e = assertThrows(IllegalStateException.class, () -> guard(mavenJob, "cfg-2"));
        assertTrue(e.getMessage().contains("cannot mask them in the console output"), e.getMessage());

        // Freestyle is never masked.
        FreeStyleProject free = r.createFreeStyleProject("free");
        assertThrows(IllegalStateException.class, () -> guard(free, "cfg-1"));
    }

    @Test
    @Issue("SECURITY-3809")
    void failureExplainsItselfInTheBuildLog(JenkinsRule r) throws Exception {
        FreeStyleProject free = r.createFreeStyleProject("free");
        assertThrows(IllegalStateException.class, () -> guard(free, "cfg-1"));

        String text = logText();
        assertTrue(text.contains("cannot mask them in the console output"), text);
        assertTrue(text.contains("my-settings"), text);
        assertTrue(text.contains("cfg-1"), text);
        assertTrue(text.contains(PROP + "=true"), text);
        // The advice must not leak the secret it is refusing to provision.
        assertTrue(!text.contains("s3cr3t"), text);
    }

    @Test
    @Issue("SECURITY-3809")
    void noSecretsIsAlwaysAllowed(JenkinsRule r) throws Exception {
        FreeStyleProject free = r.createFreeStyleProject("free");
        log = new ByteArrayOutputStream();
        assertDoesNotThrow(() -> MavenSettingsSecretGuard.failIfSecretsCannotBeMasked(
                free,
                MvnConsoleLogFilter.Slot.SETTINGS,
                List.of(),
                "clean-settings",
                "cfg-clean",
                LOGGER,
                new StreamTaskListener(log, StandardCharsets.UTF_8)));
    }

    @Test
    @Issue("SECURITY-3809")
    void nullJobFailsClosed(JenkinsRule r) throws Exception {
        assertThrows(IllegalStateException.class, () -> guard(null, "cfg-1"));
    }

    @Test
    @Issue("SECURITY-3809")
    void escapeHatchIsReadAtCallTimeAndWarns(JenkinsRule r) throws Exception {
        FreeStyleProject free = r.createFreeStyleProject("free");
        try (LogRecorder recorder = new LogRecorder().record(MvnSettingsProvider.class, Level.WARNING).capture(10)) {
            // Unset: fails, and logs nothing - the hatch is evaluated last, so there is no suppressed
            // failure to report.
            assertThrows(IllegalStateException.class, () -> guard(free, "cfg-1"));
            assertEquals(List.of(), recorder.getRecords());

            // Set after the class was loaded: honoured, so the value is read per call, not cached.
            System.setProperty(PROP, "true");
            assertDoesNotThrow(() -> guard(free, "cfg-1"));

            assertEquals(1, recorder.getRecords().size());
            LogRecord record = recorder.getRecords().get(0);
            assertEquals(Level.WARNING, record.getLevel());
            assertTrue(record.getMessage().contains(MavenSettingsSecretGuard.ESCAPE_HATCH_WARNING), record.getMessage());
            assertTrue(Arrays.toString(record.getParameters()).contains("free"), Arrays.toString(record.getParameters()));
        } finally {
            System.clearProperty(PROP);
        }
    }

    @Test
    @Issue("SECURITY-3809")
    void hatchDoesNotWarnForAMaskedJob(JenkinsRule r) throws Exception {
        MavenModuleSet mavenJob = r.createProject(MavenModuleSet.class, "mvn-job");
        mavenJob.setSettings(new MvnSettingsProvider("cfg-1"));
        try (LogRecorder recorder = new LogRecorder().record(MvnSettingsProvider.class, Level.WARNING).capture(10)) {
            System.setProperty(PROP, "true");
            assertDoesNotThrow(() -> guard(mavenJob, "cfg-1"));
            // Nothing was suppressed here, so a warning would be misleading noise.
            assertEquals(List.of(), recorder.getRecords());
        } finally {
            System.clearProperty(PROP);
        }
    }

    @Test
    @Issue("SECURITY-3809")
    void oneHatchCoversBothSettingsSlots(JenkinsRule r) throws Exception {
        // Deliberate: a single opt-out governs every check in the plugin. Splitting it per call site
        // would mean discovering and setting several properties to unblock one job, for no extra safety -
        // the risk and the judgement an admin makes before enabling it are identical in each case.
        FreeStyleProject free = r.createFreeStyleProject("free");
        try {
            System.setProperty(AllowSecrets.PROPERTY, "true");
            log = new ByteArrayOutputStream();
            assertDoesNotThrow(() -> MavenSettingsSecretGuard.failIfSecretsCannotBeMasked(
                    free,
                    MvnConsoleLogFilter.Slot.GLOBAL_SETTINGS,
                    SECRETS,
                    "my-global-settings",
                    "cfg-1",
                    Logger.getLogger(MvnGlobalSettingsProvider.class.getName()),
                    new StreamTaskListener(log, StandardCharsets.UTF_8)));
            assertDoesNotThrow(() -> guard(free, "cfg-1"));
        } finally {
            System.clearProperty(AllowSecrets.PROPERTY);
        }
    }
}
