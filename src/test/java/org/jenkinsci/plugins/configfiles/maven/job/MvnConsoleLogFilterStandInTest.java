package org.jenkinsci.plugins.configfiles.maven.job;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import hudson.model.FreeStyleProject;
import hudson.model.ItemGroup;
import java.io.File;
import java.util.Collection;
import org.junit.jupiter.api.Test;
import org.jvnet.hudson.test.Issue;
import org.jvnet.hudson.test.JenkinsRule;
import org.jvnet.hudson.test.junit.jupiter.WithJenkins;

/**
 * Covers the predicate rows a real maven job cannot produce.
 * <p>
 * {@code MavenModule} instances are materialised by POM parsing during a build and always hang off a
 * {@code MavenModuleSet}, so no genuine module can exercise the "module with a foreign parent" branch.
 * The predicate compares {@link Class#getSimpleName()} rather than types - it has to, since maven-plugin
 * is a test-scope dependency - so classes of the same simple name drive exactly the same comparisons and
 * make the branch testable. Deliberately in its own file: the stand-ins would otherwise shadow the real
 * {@code hudson.maven} imports used by {@link MvnConsoleLogFilterTest}.
 */
@WithJenkins
class MvnConsoleLogFilterStandInTest {

    @Test
    @Issue("SECURITY-3809")
    void moduleWithForeignParentFailsClosed(JenkinsRule r) throws Exception {
        MavenModule orphan = new MavenModule(r.jenkins, "orphan");
        assertEquals("MavenModule", orphan.getClass().getSimpleName(), "stand-in must impersonate the name");

        // Recognised as a module, but not one belonging to a maven job, so it must not count as masked.
        assertNull(MvnConsoleLogFilter.owningMavenModuleSet(orphan), "module with a non-maven parent");
        assertFalse(MvnConsoleLogFilter.willMaskConsole(orphan), "module with a non-maven parent");
    }

    @Test
    @Issue("SECURITY-3809")
    void moduleUnderAMavenParentIsMasked(JenkinsRule r) throws Exception {
        MavenModuleSet moduleSet = new MavenModuleSet();
        MavenModule owned = new MavenModule(moduleSet, "owned");
        assertEquals("MavenModuleSet", moduleSet.getClass().getSimpleName(), "stand-in must impersonate the name");

        // The positive module row, reached without running Maven.
        assertSame(moduleSet, MvnConsoleLogFilter.owningMavenModuleSet(owned), "module under a maven job");
        assertTrue(MvnConsoleLogFilter.willMaskConsole(owned), "module under a maven job");
    }

    @Test
    @Issue("SECURITY-3809")
    void matchingIsOnTheExactSimpleName(JenkinsRule r) throws Exception {
        // Documents D6: a name that merely resembles the maven types is not accepted. Subclasses of the
        // real MavenModuleSet fall in here too, and failing closed is the intended direction.
        MavenModuleSetish lookalike = new MavenModuleSetish();
        MavenModule child = new MavenModule(lookalike, "child");
        assertNull(MvnConsoleLogFilter.owningMavenModuleSet(child), "near-miss parent name");
        assertFalse(MvnConsoleLogFilter.willMaskConsole(child), "near-miss parent name");
    }

    /**
     * Stands in for {@code hudson.maven.MavenModule} by name. Extending {@link FreeStyleProject} keeps it
     * constructible; only its simple name and its parent matter to the predicate.
     */
    private static final class MavenModule extends FreeStyleProject {
        @SuppressWarnings({"unchecked", "rawtypes"})
        MavenModule(ItemGroup<?> parent, String name) {
            super((ItemGroup) parent, name);
        }
    }

    /** Stands in for {@code hudson.maven.MavenModuleSet} by name. */
    private static final class MavenModuleSet extends StubItemGroup {}

    /** A parent whose name is close to, but not, the one the predicate accepts. */
    private static final class MavenModuleSetish extends StubItemGroup {}

    /**
     * Nothing beyond {@code getClass().getSimpleName()} is called on these, so the {@link ItemGroup}
     * contract is left unimplemented rather than faked.
     */
    private abstract static class StubItemGroup implements ItemGroup<FreeStyleProject> {
        @Override
        public String getFullName() {
            throw new UnsupportedOperationException();
        }

        @Override
        public String getFullDisplayName() {
            throw new UnsupportedOperationException();
        }

        @Override
        public Collection<FreeStyleProject> getItems() {
            throw new UnsupportedOperationException();
        }

        @Override
        public String getUrl() {
            throw new UnsupportedOperationException();
        }

        @Override
        public String getUrlChildPrefix() {
            throw new UnsupportedOperationException();
        }

        @Override
        public FreeStyleProject getItem(String name) {
            throw new UnsupportedOperationException();
        }

        @Override
        public File getRootDirFor(FreeStyleProject child) {
            throw new UnsupportedOperationException();
        }

        @Override
        public void onDeleted(FreeStyleProject item) {
            throw new UnsupportedOperationException();
        }

        @Override
        public String getDisplayName() {
            throw new UnsupportedOperationException();
        }

        @Override
        public File getRootDir() {
            throw new UnsupportedOperationException();
        }

        @Override
        public void save() {
            throw new UnsupportedOperationException();
        }
    }
}
