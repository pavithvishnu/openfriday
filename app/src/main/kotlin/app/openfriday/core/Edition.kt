package app.openfriday.core

import app.openfriday.BuildConfig

/**
 * Two editions are built from the same code. "Standard" declares no SMS, notification access or Accessibility, because
 * Play Protect in India and some other countries blocks downloaded apps that do. "Full" adds those three (see
 * src/full/AndroidManifest.xml) and is installed with ADB. Both share the package name and signing key, so either one
 * installs over the other and keeps the data.
 */
object Edition {
    val FULL: Boolean = BuildConfig.FULL_EDITION
    const val INSTALL_GUIDE = "https://github.com/pavithvishnu/openfriday#full-edition"
}
