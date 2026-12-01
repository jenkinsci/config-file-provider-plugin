package org.jenkinsci.plugins.configfiles.maven.job;

import com.cloudbees.plugins.credentials.CredentialsProvider;
import com.cloudbees.plugins.credentials.CredentialsScope;
import com.cloudbees.plugins.credentials.CredentialsStore;
import com.cloudbees.plugins.credentials.domains.Domain;
import com.cloudbees.plugins.credentials.impl.UsernamePasswordCredentialsImpl;
import hudson.EnvVars;
import hudson.Launcher;
import hudson.model.AbstractBuild;
import hudson.model.BuildListener;
import hudson.model.Cause.UserIdCause;
import hudson.model.FreeStyleBuild;
import hudson.model.FreeStyleProject;
import hudson.model.Result;
import hudson.tasks.Maven;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import org.jenkinsci.plugins.configfiles.GlobalConfigFiles;
import org.jenkinsci.plugins.configfiles.maven.MavenSettingsConfig;
import org.jenkinsci.plugins.configfiles.maven.security.ServerCredentialMapping;
import org.junit.jupiter.api.Test;
import org.jvnet.hudson.test.Issue;
import org.jvnet.hudson.test.JenkinsRule;
import org.jvnet.hudson.test.SingleFileSCM;
import org.jvnet.hudson.test.TestBuilder;
import org.jvnet.hudson.test.ToolInstallations;
import org.jvnet.hudson.test.junit.jupiter.WithJenkins;

/**
 * End-to-end reproduction of the reported SECURITY-3809 attack: a freestyle job using core's
 * "Invoke top-level Maven targets" step with a provided settings.xml, followed by a step that prints the
 * settings file. Before the fix the credential appeared in the build log; now the build fails first.
 * <p>
 * Unlike the other tests here, this one drives core's real {@code hudson.tasks.Maven} step rather than
 * calling the provider API directly, so it also demonstrates that the failure actually aborts the build.
 */
@WithJenkins
class MvnSettingsPoc2Test {

    private static final String PASSWORD = "s3cr3t-poc2-e2e";

    private static final String MINIMAL_POM = "<project>\n"
            + "  <modelVersion>4.0.0</modelVersion>\n"
            + "  <groupId>test</groupId>\n"
            + "  <artifactId>test</artifactId>\n"
            + "  <version>1.0</version>\n"
            + "</project>\n";

    @Test
    @Issue("SECURITY-3809")
    void poc2NoLongerLeaksCredential(JenkinsRule j) throws Exception {
        CredentialsStore store =
                CredentialsProvider.lookupStores(j.getInstance()).iterator().next();
        UsernamePasswordCredentialsImpl credentials = new UsernamePasswordCredentialsImpl(
                CredentialsScope.GLOBAL, "poc2e2e", "dummy desc", "poc2user", PASSWORD);
        credentials.setUsernameSecret(true);
        store.addCredentials(Domain.global(), credentials);

        List<ServerCredentialMapping> mappings = new ArrayList<>();
        mappings.add(new ServerCredentialMapping("myserver", "poc2e2e"));
        MavenSettingsConfig config = new MavenSettingsConfig(
                "poc2-e2e-settings",
                "poc2-e2e-settings",
                "",
                "<settings/>",
                MavenSettingsConfig.isReplaceAllDefault,
                mappings);
        GlobalConfigFiles.get().save(config);

        FreeStyleProject p = j.createFreeStyleProject("poc2");
        // Step 1 of the POC: a minimal pom, so Maven does not abort before reading the settings.
        p.setScm(new SingleFileSCM("pom.xml", MINIMAL_POM));
        // Step 2: Invoke top-level Maven targets, Advanced -> Settings file -> Provided settings.xml.
        p.getBuildersList()
                .add(new Maven(
                        "validate",
                        ToolInstallations.configureMaven35().getName(),
                        null,
                        null,
                        null,
                        false,
                        new MvnSettingsProvider(config.id),
                        null));
        // Step 3: the leak - print the provisioned settings file.
        p.getBuildersList().add(new PrintSettingsBuilder());

        FreeStyleBuild build = p.scheduleBuild2(0, new UserIdCause()).get();

        j.assertBuildStatus(Result.FAILURE, build);
        j.assertLogContains("cannot mask them in the console output", build);
        j.assertLogNotContains(PASSWORD, build);
    }

    /**
     * The {@code cat $MVN_SETTINGS} half of the POC. It must never get to run, but if the fail-fast ever
     * regresses this is what turns that into a visible test failure rather than a silent one.
     */
    private static final class PrintSettingsBuilder extends TestBuilder {
        @Override
        public boolean perform(AbstractBuild<?, ?> build, Launcher launcher, BuildListener listener)
                throws InterruptedException, IOException {
            EnvVars environment = build.getEnvironment(listener);
            String settingsPath = environment.get("MVN_SETTINGS");
            if (settingsPath != null && build.getWorkspace() != null) {
                listener.getLogger()
                        .println("SETTINGS: " + build.getWorkspace().child(settingsPath).readToString());
            }
            return true;
        }
    }
}
