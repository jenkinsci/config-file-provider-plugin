/*
 The MIT License

 Copyright (c) 2011, Dominik Bartholdi, Olivier Lamy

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
package org.jenkinsci.plugins.configfiles.buildwrapper;

import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import edu.umd.cs.findbugs.annotations.NonNull;
import edu.umd.cs.findbugs.annotations.Nullable;
import hudson.EnvVars;
import org.jenkinsci.lib.configprovider.model.Config;
import org.jenkinsci.lib.configprovider.model.ConfigFileManager;
import org.jenkinsci.plugins.configfiles.ConfigFiles;

import hudson.AbortException;
import hudson.FilePath;
import hudson.model.Run;
import hudson.model.TaskListener;

public class ManagedFileUtil {

    /**
     * provisions (publishes) the given files to the workspace.
     *
     * @param managedFiles the files to be provisioned
     * @param build        the build
     * @param workspace    target workspace
     * @param listener     the listener
     * @param tempFiles    temp files created by this method, these files should be deleted by the caller
     * @return a map of all the files copied, mapped to the path of the remote location, never <code>null</code>.
     * @throws IOException
     * @throws InterruptedException
     * @throws AbortException       config file has not been found
     *
     * @deprecated Use method that provides 'env' instead.
     */
    @Deprecated
    public static Map<ManagedFile, FilePath> provisionConfigFiles(List<ManagedFile> managedFiles, Run<?, ?> build, FilePath workspace, TaskListener listener, List<String> tempFiles) throws IOException, InterruptedException {
        return provisionConfigFiles(managedFiles, null, build, workspace, listener, tempFiles);
    }

    /**
     * provisions (publishes) the given files to the workspace.
     *
     * @param managedFiles the files to be provisioned
     * @param env          enhanced environment to use in the variable substitution
     * @param build        the build
     * @param workspace    target workspace
     * @param listener     the listener
     * @param tempFiles    temp files created by this method, these files should be deleted by the caller
     * @return a map of all the files copied, mapped to the path of the remote location, never <code>null</code>.
     * @throws IOException
     * @throws InterruptedException
     * @throws AbortException       config file has not been found
     */
    public static Map<ManagedFile, FilePath> provisionConfigFiles(List<ManagedFile> managedFiles, @Nullable EnvVars env, Run<?, ?> build, FilePath workspace, TaskListener listener, List<String> tempFiles) throws IOException, InterruptedException {

        final Map<ManagedFile, FilePath> file2Path = new HashMap<ManagedFile, FilePath>();
        listener.getLogger().println("provisioning config files...");

        for (ManagedFile managedFile : managedFiles) {
            FilePath target = ConfigFileManager.provisionConfigFile(managedFile, env, build, workspace, listener, tempFiles);
            file2Path.put(managedFile, target);
        }
        ConfigFileManager.trackUsage(managedFiles, build);

        return file2Path;
    }

    /**
     * Collects the sensitive values that would be injected into the given files, and which therefore
     * need to be masked in the console output.
     *
     * @param managedFiles the files to inspect
     * @param build        the build for which the files apply
     * @return the values to mask, never <code>null</code>; empty if none of the files inject credentials
     * @see org.jenkinsci.lib.configprovider.ConfigProvider#getSensitiveContentForMasking(Config, Run)
     */
    public static @NonNull List<String> secretsForMasking(@NonNull List<ManagedFile> managedFiles, @NonNull Run<?, ?> build) {
        List<String> secretsToMask = new ArrayList<>();
        for (List<String> secrets : secretsByFile(managedFiles, build).values()) {
            secretsToMask.addAll(secrets);
        }
        return secretsToMask;
    }

    /**
     * Same inspection as {@link #secretsForMasking(List, Run)}, but keeping track of which file injects
     * what, so that a caller can both decide whether any secrets are present and name the files
     * responsible without resolving credentials twice.
     *
     * @param managedFiles the files to inspect
     * @param build        the build for which the files apply
     * @return a map from config file id to the values that file would inject, in the order the files were
     *         given, containing only files that actually inject something; never <code>null</code>
     * @see org.jenkinsci.lib.configprovider.ConfigProvider#getSensitiveContentForMasking(Config, Run)
     */
    public static @NonNull Map<String, List<String>> secretsByFile(@NonNull List<ManagedFile> managedFiles, @NonNull Run<?, ?> build) {
        Map<String, List<String>> secretsByFile = new LinkedHashMap<>();
        for (ManagedFile managedFile : managedFiles) {
            Config config = ConfigFiles.getByIdOrNull(build, managedFile.getFileId());
            if (config != null) {
                // a missing config file is reported when it is provisioned, not here
                List<String> secrets = config.getProvider().getSensitiveContentForMasking(config, build);
                if (!secrets.isEmpty()) {
                    secretsByFile.put(managedFile.getFileId(), secrets);
                }
            }
        }
        return secretsByFile;
    }

}
