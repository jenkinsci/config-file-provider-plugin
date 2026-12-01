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
package org.jenkinsci.plugins.configfiles;

import jenkins.util.SystemProperties;
import org.kohsuke.accmod.Restricted;
import org.kohsuke.accmod.restrictions.NoExternalUse;

/**
 * The single opt-out for the SECURITY-3809 protections.
 * <p>
 * This plugin refuses to provision config files that inject credentials into a build whose console output
 * it cannot mask, because the credentials would otherwise be printed in plaintext by any later step that
 * reads the file. Setting this property re-enables the old, unsafe behaviour everywhere the check applies:
 * the "Provide Configuration files" build step, and the maven settings / global settings providers when
 * used from a job type that has no build-spanning log filter.
 * <p>
 * It is deliberately one property rather than one per call site. The risk is identical in each case, as is
 * the judgement an administrator has to make before enabling it - that no later build step echoes the
 * provisioned file - so splitting it would mean discovering and setting several properties to unblock a
 * single job, for no extra safety.
 */
@Restricted(NoExternalUse.class)
public final class AllowSecrets {

    /**
     * Name of the system property, quoted in the build log when a build is refused.
     */
    public static final String PROPERTY = "org.jenkinsci.plugins.configfiles.allowSecrets";

    private AllowSecrets() {
        // constants only
    }

    /**
     * Whether an administrator has opted out of the masking checks.
     * <p>
     * Read at call time rather than cached, so it can be flipped from the script console without a restart.
     *
     * @return <code>true</code> if unmaskable secrets may be provisioned anyway
     */
    public static boolean isEnabled() {
        return SystemProperties.getBoolean(PROPERTY);
    }
}
