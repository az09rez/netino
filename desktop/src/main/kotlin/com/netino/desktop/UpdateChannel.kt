package com.netino.desktop

import com.netino.vpn.core.Releases

/**
 * Each app has its own update channel on the project's GitHub Releases, so a release of one never offers (or
 * blocks) an update to another:
 *  - Android: "v<version>" with the APK (the phone's updater, app/.../service/Updater.kt)
 *  - Windows: "windows-v<version>" with Netino-<version>-windows-x64.msi / -portable.zip and SHA256SUMS-windows.txt
 *  - Linux:   "linux-v<version>" with Netino-<version>-linux-x64.deb / .tar.gz and SHA256SUMS-linux.txt
 * Each desktop app also has its own version number (desktop/build.gradle.kts: appVersion, linuxVersion).
 */
data class UpdateChannel(
    /** Tag prefix this channel accepts; null = any tag (Windows: older releases carried both apps under "v"). */
    val tagPrefix: String?,
    /** File names end with this; the version is what sits between "Netino-" and it. */
    val installedSuffix: String,
    val portableSuffix: String,
    val sums: String,
    /** Refuse a download that the sums file doesn't vouch for (missing file or entry). */
    val strict: Boolean = false,
) {
    fun suffix(portable: Boolean) = if (portable) portableSuffix else installedSuffix

    /**
     * The newest release of this channel above [local] in GitHub's releases list (JSON), or null; test versions only
     * with [beta] (see [Releases]). The version comes from the file name, not the tag.
     */
    fun pick(releasesJson: String, local: String, portable: Boolean, beta: Boolean = false): Updater.Release? {
        val suffix = suffix(portable)
        fun file(names: Set<String>) = names.firstOrNull { it.startsWith("Netino-") && it.endsWith(suffix) }
        return Releases.newest(releasesJson, local, beta) { tag, files ->
            if (tagPrefix != null && !tag.startsWith(tagPrefix)) null else file(files)?.removePrefix("Netino-")?.removeSuffix(suffix)
        }?.let { f ->
            val name = file(f.assets.keys)!!
            Updater.Release(f.version, name, f.assets.getValue(name), f.assets[sums], f.page, f.beta)
        }
    }

    companion object {
        val WINDOWS = UpdateChannel(null, "-windows-x64.msi", "-windows-x64-portable.zip", "SHA256SUMS-windows.txt")
        val LINUX = UpdateChannel("linux-v", "-linux-x64.deb", "-linux-x64.tar.gz", "SHA256SUMS-linux.txt", strict = true)

        /** This computer's channel. */
        val current get() = if (Platform.isLinux) LINUX else WINDOWS
    }
}
