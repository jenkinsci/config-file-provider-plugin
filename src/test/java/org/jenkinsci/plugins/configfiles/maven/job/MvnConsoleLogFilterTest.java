package org.jenkinsci.plugins.configfiles.maven.job;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import hudson.matrix.AxisList;
import hudson.matrix.MatrixConfiguration;
import hudson.matrix.MatrixProject;
import hudson.matrix.TextAxis;
import hudson.maven.MavenModuleSet;
import hudson.model.FreeStyleProject;
import org.junit.jupiter.api.Test;
import org.jvnet.hudson.test.Issue;
import org.jvnet.hudson.test.JenkinsRule;
import org.jvnet.hudson.test.junit.jupiter.WithJenkins;

/**
 * Tests the single predicate deciding whether this plugin masks a job's console output. Everything the
 * SECURITY-3809 fail-fast does hangs off this, so each row of the table is pinned individually.
 */
@WithJenkins
class MvnConsoleLogFilterTest {

    @Test
    @Issue("SECURITY-3809")
    void willMaskConsoleTable(JenkinsRule r) throws Exception {
        // No job at all: fail closed rather than assume safety.
        assertFalse(MvnConsoleLogFilter.willMaskConsole(null), "null job");

        // A maven job is masked, and resolves to itself as the settings carrier.
        MavenModuleSet mavenJob = r.createProject(MavenModuleSet.class, "mvn-job");
        assertTrue(MvnConsoleLogFilter.willMaskConsole(mavenJob), "MavenModuleSet");
        assertSame(mavenJob, MvnConsoleLogFilter.owningMavenModuleSet(mavenJob));

        // Freestyle: the reported SECURITY-3809 shape. No build-spanning filter is installed.
        FreeStyleProject free = r.createFreeStyleProject("free");
        assertFalse(MvnConsoleLogFilter.willMaskConsole(free), "FreeStyleProject");

        // Matrix: an AbstractBuild whose parent is a MatrixConfiguration, so equally unmasked.
        MatrixProject matrix = r.createProject(MatrixProject.class, "matrix-job");
        matrix.setAxes(new AxisList(new TextAxis("os", "linux")));
        MatrixConfiguration configuration = matrix.getItems().iterator().next();
        assertNotNull(configuration, "matrix configuration should exist after setAxes");
        assertFalse(MvnConsoleLogFilter.willMaskConsole(configuration), "MatrixConfiguration");
        assertFalse(MvnConsoleLogFilter.willMaskConsole(matrix), "MatrixProject");
    }

    @Test
    @Issue("SECURITY-3809")
    void settingsProviderIsReadPerSlot(JenkinsRule r) throws Exception {
        MavenModuleSet mavenJob = r.createProject(MavenModuleSet.class, "mvn-job");
        MvnSettingsProvider settings = new MvnSettingsProvider("cfg-settings");
        MvnGlobalSettingsProvider globalSettings = new MvnGlobalSettingsProvider("cfg-global");
        mavenJob.setSettings(settings);
        mavenJob.setGlobalSettings(globalSettings);

        assertSame(settings, MvnConsoleLogFilter.settingsProviderIn(mavenJob, MvnConsoleLogFilter.Slot.SETTINGS));
        assertSame(
                globalSettings,
                MvnConsoleLogFilter.settingsProviderIn(mavenJob, MvnConsoleLogFilter.Slot.GLOBAL_SETTINGS));
    }
}
