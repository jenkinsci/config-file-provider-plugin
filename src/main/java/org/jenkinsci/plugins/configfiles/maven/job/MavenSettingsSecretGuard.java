/*
 The MIT License

 Copyright (c) 2026, CloudBees Inc.

 Permission is hereby granted, free of charge, to any person obtaining a copy
 of this software and associated documentation files (the "Software"), to deal
 in the Software without restriction, including without limitation the rights
 to use, copy, modify, merge, publish, distribute, sublicense, and/or sell
 copies of the Software, and to permit persons to whom the Software is
 furnished to do so, subject to the following conditions:

 The above copyright notice and this permission notice shall be included in
 all copies or substantial portions of the Software.

 THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR
 IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY,
 FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE
 AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER
 LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM,
 OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN
 THE SOFTWARE.
 */
package org.jenkinsci.plugins.configfiles.maven.job;

import edu.umd.cs.findbugs.annotations.CheckForNull;
import edu.umd.cs.findbugs.annotations.NonNull;
import hudson.model.Job;
import hudson.model.TaskListener;
import java.util.List;
import java.util.logging.Level;
import java.util.logging.Logger;
import org.jenkinsci.plugins.configfiles.AllowSecrets;
import org.jenkinsci.plugins.configfiles.maven.job.MvnConsoleLogFilter.Slot;

/**
 * Refuses to provision a maven settings file that injects credentials into a build whose console output
 * this plugin cannot mask (SECURITY-3809).
 * <p>
 * {@link MvnConsoleLogFilter} masks the settings providers it can reach through the owning
 * {@code MavenModuleSet}. Anything else - a freestyle or matrix job running the {@code Maven} build step,
 * or a maven job whose build step points at a config other than the job's own - has no log filter
 * spanning the rest of the build, so a later step that prints the settings file would leak the
 * credentials in plaintext. Failing the build is the only honest option there; the alternative would be
 * provisioning secrets we have promised to mask and then not masking them.
 */
final class MavenSettingsSecretGuard {

    /**
     * Stable substring of the warning logged when an escape hatch suppresses a failure. Asserted by tests.
     */
    static final String ESCAPE_HATCH_WARNING = "provisioning maven settings with secrets (escape hatch active)";

    private MavenSettingsSecretGuard() {
        // static utility
    }

    /**
     * Fails the build unless the given secrets will be masked in its console output.
     * <p>
     * Call this after the config has been resolved but <em>before</em> credentials are substituted into
     * the file content and before the file is written, so that a rejected build leaves nothing behind.
     *
     * @param job the build's parent job, may be {@code null}
     * @param slot which of the module set's two settings properties the caller would occupy
     * @param secrets the secrets that would be injected; an empty list is always allowed
     * @param configName name of the offending config, for the build log
     * @param configId id of the config being provisioned - masking is per config, so this is compared
     *                 against the config the job's own provider installs in {@code slot}
     * @param logger the calling provider's logger, so the escape-hatch warning is attributed to it
     * @param listener the build listener, used to explain the failure in the build log
     * @throws IllegalStateException if the secrets would not be masked and {@link AllowSecrets} is not set
     */
    static void failIfSecretsCannotBeMasked(
            @CheckForNull Job<?, ?> job,
            @NonNull Slot slot,
            @NonNull List<String> secrets,
            @NonNull String configName,
            @NonNull String configId,
            @NonNull Logger logger,
            @NonNull TaskListener listener) {

        if (secrets.isEmpty()) {
            return;
        }
        if (willBeMasked(job, slot, configId)) {
            return;
        }
        // The hatch is checked last on purpose: only here do we know a real failure is being suppressed,
        // which is what makes the warning below worth logging.
        if (AllowSecrets.isEnabled()) {
            logger.log(
                    Level.WARNING,
                    "{0}: " + ESCAPE_HATCH_WARNING,
                    job == null ? "(unknown job)" : job.getFullName());
            return;
        }

        String summary = "The Maven " + slot.description() + " '" + configName + "' (id: " + configId
                + ") injects credentials, but this job type cannot mask them in the console output.";
        StringBuilder message = new StringBuilder();
        message.append("ERROR: ").append(summary).append("\n");
        message.append("Any later build step that reads the settings file would print the credentials in plaintext.\n");
        message.append("Use the 'Provide Configuration files' option in the Build Environment section (which masks\n");
        message.append("secrets) and pass the file to Maven yourself, or use a Maven-project job.\n");
        message.append("\n");
        message.append("To override this check (not recommended), set:\n");
        message.append("  -D").append(AllowSecrets.PROPERTY).append("=true");
        listener.getLogger().println(message.toString());
        throw new IllegalStateException(summary);
    }

    /**
     * Whether the secrets of the config {@code configId} will be masked for builds of {@code job}.
     * <p>
     * Being a maven job is not enough. {@link MvnConsoleLogFilter} masks the secrets of the config that
     * the module set's own provider references, so a build step pointing at a <em>different</em> config
     * is unmasked even in a job type this plugin otherwise covers. Comparing config ids rather than
     * provider instances is what makes a delegating/subclassed provider wrapping the same config count
     * as masked, since that is exactly what the filter would mask.
     */
    private static boolean willBeMasked(@CheckForNull Job<?, ?> job, @NonNull Slot slot, @NonNull String configId) {
        Object mavenModuleSet = MvnConsoleLogFilter.owningMavenModuleSet(job);
        if (mavenModuleSet == null) {
            return false;
        }
        Object installed = MvnConsoleLogFilter.settingsProviderIn(mavenModuleSet, slot);
        String maskedConfigId = null;
        if (installed instanceof MvnSettingsProvider) {
            maskedConfigId = ((MvnSettingsProvider) installed).getSettingsConfigId();
        } else if (installed instanceof MvnGlobalSettingsProvider) {
            maskedConfigId = ((MvnGlobalSettingsProvider) installed).getSettingsConfigId();
        }
        return configId.equals(maskedConfigId);
    }
}
