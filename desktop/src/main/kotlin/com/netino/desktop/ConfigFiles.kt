package com.netino.desktop

import com.netino.vpn.core.WireGuardCore
import com.netino.vpn.data.LinkParser
import com.netino.vpn.data.Repository
import com.netino.vpn.data.Server
import java.io.ByteArrayInputStream
import java.io.File
import java.util.zip.ZipInputStream

/**
 * Config files, as on the phone: WireGuard `.conf` files (one server each, named after the file), `.zip` archives of
 * them (as the WireGuard app exports) and text files of share links; and a WireGuard server saved as `.conf`.
 */
object ConfigFiles {

    /** What was found in the files: servers, AmneziaWG configs (not supported) and unreadable ones. */
    data class Parsed(val servers: List<Server>, val amnezia: Int, val invalid: Int)

    private const val MAX_BYTES = 512 * 1024
    private const val MAX_ZIP_ENTRIES = 200

    /** Blocking (file reading): not on the UI thread. */
    fun parse(files: List<File>): Parsed {
        val servers = mutableListOf<Server>()
        var amnezia = 0
        var invalid = 0
        for (f in files) {
            // An archive may be bigger than one config: its entries are limited one by one
            val limit = if (f.name.endsWith(".zip", true)) MAX_ZIP_ENTRIES * MAX_BYTES else MAX_BYTES
            val bytes = runCatching { f.takeIf { it.length() <= limit }?.readBytes() }.getOrNull()
            if (bytes == null) { invalid++; continue }
            val entries = if (isZip(bytes)) unzip(bytes) else listOf(f.name to bytes)
            if (entries.isEmpty()) invalid++
            for ((name, data) in entries) {
                val text = data.toString(Charsets.UTF_8).removePrefix("\uFEFF")
                if (text.contains("[Interface]", ignoreCase = true)) when (WireGuardCore.check(text)) {
                    WireGuardCore.Check.OK -> LinkParser.parseWireGuardConf(text, baseName(name))?.let { servers += it } ?: invalid++
                    WireGuardCore.Check.AMNEZIA -> amnezia++
                    WireGuardCore.Check.INVALID -> invalid++
                } else {
                    val parsed = LinkParser.parseMany(text)
                    if (parsed.isEmpty()) invalid++ else servers += parsed
                }
            }
        }
        return Parsed(servers, amnezia, invalid)
    }

    /** Adds what the files hold; returns the message for the user, and how many were added. */
    fun import(files: List<File>): Pair<Int, String> {
        val p = parse(files)
        val added = Repository.addServers(p.servers)
        val text = buildList {
            add(when {
                added > 0 -> L.t("$added سرور اضافه شد", "$added servers added")
                p.servers.isNotEmpty() -> L.t("این سرورها از قبل هستند", "These servers are already there")
                else -> L.t("کانفیگ معتبری پیدا نشد", "No valid config found")
            })
            if (p.amnezia > 0) add(L.t("${p.amnezia} کانفیگ AmneziaWG (پشتیبانی نمی‌شود)", "${p.amnezia} AmneziaWG (not supported)"))
            if (p.invalid > 0 && added > 0) add(L.t("${p.invalid} نامعتبر", "${p.invalid} invalid"))
        }.joinToString(" • ")
        return added to text
    }

    /**
     * [s] as WireGuard files (name → text). WARP in WARP has two hops, so both are given: the outer one alone is a
     * working plain WARP config.
     */
    fun wireGuardFiles(s: Server): List<Pair<String, String>> {
        val inner = s.wgConf ?: return emptyList()
        val base = fileName(s.name)
        val outer = s.wgOuter ?: return listOf("$base.conf" to inner.trim() + "\n")
        return listOf("${base.take(9)}_outer.conf" to outer.trim() + "\n", "${base.take(9)}_inner.conf" to inner.trim() + "\n")
    }

    /** The WireGuard app names a tunnel after the file and only accepts 1-15 of [A-Za-z0-9_=+.-]. */
    internal fun fileName(name: String) =
        name.replace(Regex("[^A-Za-z0-9_=+.-]+"), "_").trim('_').take(15).trimEnd('_').ifEmpty { "netino" }

    /** "de-frankfurt.conf" → "de-frankfurt". */
    private fun baseName(name: String) = name.substringAfterLast('/').substringBeforeLast('.').trim()

    private fun isZip(b: ByteArray) = b.size > 4 && b[0] == 'P'.code.toByte() && b[1] == 'K'.code.toByte() && b[2].toInt() == 3 && b[3].toInt() == 4

    private fun unzip(bytes: ByteArray): List<Pair<String, ByteArray>> = runCatching {
        val out = mutableListOf<Pair<String, ByteArray>>()
        ZipInputStream(ByteArrayInputStream(bytes)).use { zip ->
            while (out.size < MAX_ZIP_ENTRIES) {
                val e = zip.nextEntry ?: break
                if (!e.isDirectory && (e.name.endsWith(".conf", true) || e.name.endsWith(".txt", true)))
                    zip.readNBytes(MAX_BYTES + 1).takeIf { it.size <= MAX_BYTES }?.let { out += e.name to it }
            }
        }
        out
    }.getOrDefault(emptyList())
}
