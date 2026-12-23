package com.netino.vpn.core

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/**
 * Picks the update to offer from the project's GitHub releases. A test version is a GitHub *pre-release* with an
 * ordinary, higher version number: only people who asked for test versions are offered it. Once it proved itself
 * the same files are made a normal release, so what everyone gets is exactly what was tried.
 */
object Releases {

    /** Recent releases of every app (they share the repository). */
    const val URL = "https://api.github.com/repos/az09rez/netino/releases?per_page=40"

    data class Found(val version: String, val assets: Map<String, String>, val notes: String, val page: String, val beta: Boolean)

    /** "2.0.10" > "2.0.9"; non-numeric parts count as 0. */
    fun isNewer(remote: String, local: String): Boolean {
        val r = remote.removePrefix("v").split('.').map { it.toIntOrNull() ?: 0 }
        val l = local.removePrefix("v").split('.').map { it.toIntOrNull() ?: 0 }
        for (i in 0 until maxOf(r.size, l.size)) {
            val a = r.getOrElse(i) { 0 }; val b = l.getOrElse(i) { 0 }
            if (a != b) return a > b
        }
        return false
    }

    /**
     * The highest version above [local] in GitHub's list ([json]), test versions only with [beta]. [version] says
     * which releases are this app's: the version for a tag and its file names, or null for another app's release
     * (or one whose files aren't uploaded yet).
     */
    fun newest(json: String, local: String, beta: Boolean, version: (tag: String, files: Set<String>) -> String?): Found? {
        fun JsonObject.text(k: String) = this[k]?.jsonPrimitive?.contentOrNull.orEmpty()
        return Json.parseToJsonElement(json).jsonArray.map { it.jsonObject }
            .filter { it.text("draft") != "true" && (beta || it.text("prerelease") != "true") }
            .mapNotNull { o ->
                val files = o["assets"]?.jsonArray.orEmpty().map { it.jsonObject }.associate { it.text("name") to it.text("browser_download_url") }
                val v = version(o.text("tag_name"), files.keys) ?: return@mapNotNull null
                Found(v, files, o.text("body"), o.text("html_url"), o.text("prerelease") == "true")
            }
            .filter { isNewer(it.version, local) }
            .maxWithOrNull { a, b -> if (isNewer(a.version, b.version)) 1 else if (isNewer(b.version, a.version)) -1 else 0 }
    }
}
