/*
 The MIT License

 Copyright (c) 2023, CloudBees Inc.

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
import hudson.Extension;
import hudson.console.ConsoleLogFilter;
import hudson.model.AbstractBuild;
import hudson.model.ItemGroup;
import hudson.model.Job;
import hudson.model.Run;
import hudson.util.Secret;
import jenkins.util.JenkinsJVM;
import org.apache.commons.beanutils.PropertyUtils;
import org.jenkinsci.plugins.credentialsbinding.masking.SecretPatterns;

import java.io.IOException;
import java.io.OutputStream;
import java.io.PrintStream;
import java.lang.reflect.InvocationTargetException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.function.Supplier;
import java.util.logging.Level;
import java.util.logging.Logger;
import java.util.regex.Pattern;

/**
 * Extension to mask any sensitive credentials provided by this plugin in maven settings (local or global) for the maven job type.
 */
@Extension
public class MvnConsoleLogFilter extends ConsoleLogFilter {

    private static final Logger LOGGER = Logger.getLogger(MvnConsoleLogFilter.class.getName());

    /**
     * The maven job types are only referenceable by name: {@code maven-plugin} is a test-scope
     * dependency, so {@code MavenModuleSet} and {@code MavenModule} cannot be named as types here.
     */
    private static final String MAVEN_MODULE_SET = "MavenModuleSet";
    private static final String MAVEN_MODULE = "MavenModule";

    /**
     * Resolves the {@code MavenModuleSet} carrying the {@code settings}/{@code globalSettings}
     * properties for the given job, or {@code null} when this plugin does not mask that job's console.
     * <p>
     * A {@code MavenModuleSet} answers for itself; a {@code MavenModule} answers with its parent module
     * set, which is how per-module build logs get masked (SECURITY-3809). Everything else - freestyle,
     * matrix, pipeline, folders - answers {@code null}, which is deliberately the fail-closed direction:
     * an unrecognised job type is treated as unmasked rather than assumed safe.
     *
     * @param job the job to inspect, may be {@code null}
     * @return the owning {@code MavenModuleSet} as an {@link Object}, or {@code null} if none
     */
    static @CheckForNull Object owningMavenModuleSet(@CheckForNull Job<?, ?> job) {
        if (job == null) {
            return null;
        }
        if (MAVEN_MODULE_SET.equals(job.getClass().getSimpleName())) {
            return job;
        }
        if (MAVEN_MODULE.equals(job.getClass().getSimpleName())) {
            ItemGroup<?> moduleSet = job.getParent();
            if (moduleSet != null && MAVEN_MODULE_SET.equals(moduleSet.getClass().getSimpleName())) {
                return moduleSet;
            }
        }
        return null;
    }

    /**
     * Whether this plugin masks secrets in the console output of the given job's builds.
     *
     * @param job the job to inspect, may be {@code null}
     * @return {@code true} only when masking is known to be installed
     */
    static boolean willMaskConsole(@CheckForNull Job<?, ?> job) {
        return owningMavenModuleSet(job) != null;
    }

    /**
     * Reads the settings provider installed in the given slot of a {@code MavenModuleSet}.
     *
     * @param mavenModuleSet the module set, as returned by {@link #owningMavenModuleSet(Job)}
     * @param slot which of the two settings properties to read
     * @return the configured provider, or {@code null} if none is set or the property is unreadable
     */
    static @CheckForNull Object settingsProviderIn(@NonNull Object mavenModuleSet, @NonNull Slot slot) {
        try {
            return PropertyUtils.getProperty(mavenModuleSet, slot.propertyName());
        } catch (IllegalAccessException | InvocationTargetException | NoSuchMethodException e) {
            LOGGER.log(Level.WARNING, "Unable to read " + slot.propertyName() + " from " + mavenModuleSet, e);
            return null;
        }
    }

    @Override
    public OutputStream decorateLogger(Run build, OutputStream logger) throws IOException, InterruptedException {
        if (build instanceof AbstractBuild) {
            Object mavenModuleSet = owningMavenModuleSet(build.getParent());
            if (mavenModuleSet != null) {
                List<String> secretValues = new ArrayList<>();
                try { //Maven
                    Object settings = PropertyUtils.getProperty(mavenModuleSet, Slot.SETTINGS.propertyName());
                    if (settings instanceof MvnSettingsProvider) {
                        MvnSettingsProvider provider = (MvnSettingsProvider) settings;
                        secretValues.addAll(provider.getSensitiveContentForMasking((AbstractBuild)build));
                    }
                    Object globalSettings = PropertyUtils.getProperty(mavenModuleSet, Slot.GLOBAL_SETTINGS.propertyName());
                    if (globalSettings instanceof MvnGlobalSettingsProvider) {
                        MvnGlobalSettingsProvider provider = (MvnGlobalSettingsProvider) globalSettings;
                        secretValues.addAll(provider.getSensitiveContentForMasking((AbstractBuild)build));
                    }
                } catch (IllegalAccessException | InvocationTargetException | NoSuchMethodException e) {
                    LOGGER.log(Level.WARNING, "Unable to mask secrets for " + build.getParent().getFullName() + "#" + build.getNumber(), e);
                    PrintStream ps = new PrintStream(logger, false, build.getCharset());
                    e.printStackTrace(ps);
                    ps.flush();
                    assert false : "MavenModuleSet API has changed in an incompatable way";
                }
                if (!secretValues.isEmpty()) {
                    final Secret pattern = Secret.fromString(SecretPatterns.getAggregateSecretPattern(secretValues).pattern());
                    return new SecretPatterns.MaskingOutputStream(logger,
                            () -> Pattern.compile(pattern.getPlainText()),
                            build.getCharset().name());
                }
            }
        }
        return logger;
    }

    /**
     * Which of a {@code MavenModuleSet}'s two settings properties is under consideration.
     */
    enum Slot {
        SETTINGS("settings", "settings config"),
        GLOBAL_SETTINGS("globalSettings", "global settings config");

        private final String propertyName;
        private final String description;

        Slot(String propertyName, String description) {
            this.propertyName = propertyName;
            this.description = description;
        }

        String propertyName() {
            return propertyName;
        }

        /** Human-readable name for this kind of config, used in the build log. */
        String description() {
            return description;
        }
    }
}
