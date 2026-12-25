package com.netino.vpn.ui

import android.content.Context
import android.content.Intent
import androidx.core.content.FileProvider
import com.netino.vpn.data.Server
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * Sharing a whole category of servers (a subscription, the user's own, WARP, a group): its subscription link, or its
 * configs themselves, which work even when the link is lost. What it writes, Netino (and most clients) import back:
 * share links one per line, and WireGuard servers as `.conf` files, in a `.zip` together with the links.
 */
object CategoryShare {

    /** The share links of the servers that have one, one per line. WireGuard-only servers (WARP) have none. */
    fun links(servers: List<Server>): String = servers.mapNotNull { s -> s.link.trim().takeIf { it.isNotEmpty() } }.joinToString("\n")

    /** The servers that only exist as a WireGuard config: they go in the file as `.conf`. */
    fun wireGuardOnly(servers: List<Server>): List<Server> = servers.filter { it.link.isBlank() && it.wgConf != null }

    fun shareText(ctx: Context, text: String) {
        ctx.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text), null))
    }

    /** One file to send: `<name>.txt` of links, or `<name>.zip` when there are WireGuard servers too. */
    fun shareFile(ctx: Context, name: String, servers: List<Server>) {
        val file = writeFile(File(ctx.cacheDir, "shared"), name, servers)
        val uri = FileProvider.getUriForFile(ctx, "${ctx.packageName}.updates", file)
        val send = Intent(Intent.ACTION_SEND)
            .setType(if (file.name.endsWith(".zip")) "application/zip" else "text/plain")
            .putExtra(Intent.EXTRA_STREAM, uri)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        ctx.startActivity(Intent.createChooser(send, null))
    }

    /** Writes the file into [dir] (emptied first). Separate from the sharing so it can be tested on the JVM. */
    fun writeFile(dir: File, name: String, servers: List<Server>): File {
        dir.deleteRecursively(); dir.mkdirs()
        val base = baseName(name)
        val links = links(servers)
        val wg = wireGuardOnly(servers)
        if (wg.isEmpty()) return File(dir, "$base.txt").apply { writeText(links + "\n") }
        val zip = File(dir, "$base.zip")
        ZipOutputStream(zip.outputStream()).use { z ->
            if (links.isNotEmpty()) {
                z.putNextEntry(ZipEntry("$base.txt")); z.write((links + "\n").toByteArray()); z.closeEntry()
            }
            val used = mutableSetOf<String>()
            for (s in wg) {
                var n = ConfigFiles.fileName(s.name)
                var i = 2
                while (!used.add(n.lowercase())) n = ConfigFiles.fileName("${s.name.take(11)}_${i++}")
                // WARP in WARP: the outer config alone is a working plain WARP config (the inner one needs the outer)
                val conf = (s.wgOuter ?: s.wgConf).orEmpty().trim()
                z.putNextEntry(ZipEntry("$n.conf")); z.write((conf + "\n").toByteArray()); z.closeEntry()
            }
        }
        return zip
    }

    /** File names stay plain ASCII (some apps and file managers mangle others); a Persian name becomes "netino-servers". */
    private fun baseName(name: String) =
        name.replace(Regex("[^A-Za-z0-9_.-]+"), "-").trim('-', '.').take(40).ifEmpty { "netino-servers" }
}
