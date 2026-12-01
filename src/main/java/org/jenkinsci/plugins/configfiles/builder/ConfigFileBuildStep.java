package org.jenkinsci.plugins.configfiles.builder;

import edu.umd.cs.findbugs.annotations.SuppressFBWarnings;
import hudson.AbortException;
import hudson.Extension;
import hudson.FilePath;
import hudson.Launcher;
import hudson.model.AbstractBuild;
import hudson.model.AbstractProject;
import hudson.model.BuildListener;
import hudson.tasks.BuildStepDescriptor;
import hudson.tasks.Builder;
import org.jenkinsci.plugins.configfiles.AllowSecrets;
import org.jenkinsci.plugins.configfiles.buildwrapper.ManagedFile;
import org.jenkinsci.plugins.configfiles.buildwrapper.ManagedFileUtil;
import org.jenkinsci.plugins.configfiles.buildwrapper.Messages;
import org.jenkinsci.plugins.configfiles.common.CleanTempFilesAction;
import org.kohsuke.stapler.DataBoundConstructor;

import java.io.IOException;
import java.io.Serializable;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * @author Dominik Bartholdi (imod)
 */
public class ConfigFileBuildStep extends Builder implements Serializable {

    private static final long serialVersionUID = -5623878268985950032L;
    private static final Logger LOGGER = Logger.getLogger(ConfigFileBuildStep.class.getName());

    private List<ManagedFile> managedFiles = new ArrayList<ManagedFile>();

    @DataBoundConstructor
    public ConfigFileBuildStep(List<ManagedFile> managedFiles) {
        this.managedFiles = managedFiles;
    }
    
    public List<ManagedFile> getManagedFiles() {
        return managedFiles;
    }    

    @Override
    public boolean perform(AbstractBuild<?, ?> build, Launcher launcher, BuildListener listener) throws IOException, InterruptedException {

        if (build.getWorkspace() == null) {
            throw new IllegalStateException("the workspace does not yet exist, can't provision config files - maybe the agent is offline?");
        }

        // Check if any of the files inject secrets that would not be masked.
        // This build step runs at a fixed position and cannot install a ConsoleLogFilter
        // that spans subsequent build steps, so secrets would leak into later output.
        // One pass: the map tells us both whether any secrets are present and which files are responsible.
        Map<String, List<String>> secretsByFile = ManagedFileUtil.secretsByFile(managedFiles, build);
        if (!secretsByFile.isEmpty() && !AllowSecrets.isEnabled()) {
            Set<String> secretFileIds = secretsByFile.keySet();

            StringBuilder message = new StringBuilder();
            message.append("ERROR: This build step cannot mask credentials in the console output.\n");
            message.append("The following config file(s) inject secrets, but this build step runs at a fixed\n");
            message.append("position and cannot install a log filter that spans later build steps:\n");
            for (String fileId : secretFileIds) {
                message.append("  - ").append(fileId).append("\n");
            }
            message.append("\n");
            message.append("Use the 'Provide Configuration files' option in the Build Environment section instead.\n");
            message.append("It provisions the same files and masks secrets in the console output.\n");
            message.append("\n");
            message.append("To override this check (not recommended), set:\n");
            message.append("  -D").append(AllowSecrets.PROPERTY).append("=true");
            listener.getLogger().println(message.toString());
            throw new AbortException("Cannot provision config files that inject secrets via this build step.");
        }
        if (!secretsByFile.isEmpty()) {
            LOGGER.log(Level.WARNING, "{0}: provisioning config files with secrets via build step (escape hatch active)", build.getParent().getFullName());
        }

        List<String> tempFiles = new ArrayList<String>();

        final Map<ManagedFile, FilePath> file2Path = ManagedFileUtil.provisionConfigFiles(managedFiles, null, build, build.getWorkspace(), listener, tempFiles);

        for (String tempFile:tempFiles) {
            build.addAction(new CleanTempFilesAction(tempFile));
        }
        // Temporarily attach info about the files to be deleted to the build - this action gets removed from the build again by 'org.jenkinsci.plugins.configfiles.common.CleanTempFilesRunListener'
        build.addAction(new CleanTempFilesAction(file2Path));

        return true;
    }

    @Extension
    public static final class DescriptorImpl extends BuildStepDescriptor<Builder> {

        @Override
        public String getDisplayName() {
            return Messages.display_name();
        }

        @Override
        public boolean isApplicable(Class<? extends AbstractProject> jobType) {
            return true;
        }

    }

}
