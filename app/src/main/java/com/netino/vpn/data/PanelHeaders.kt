package com.netino.vpn.data

import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/**
 * Headers a subscription panel (Marzban, Remnawave, 3x-ui and the like) sends beside the list, read as data:
 * shown on the subscription's card, never followed or run by themselves.
 */
object PanelHeaders {
    private const val ANNOUNCE_MAX = 300

    /** `base64:` + text, or the text itself. */
    fun text(h: String?): String? {
        val t = h?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        return if (t.startsWith("base64:")) LinkParser.decodeBase64(t.removePrefix("base64:"))?.trim() else t
    }

    /** The seller's message (`announce`), on one short paragraph. */
    fun announce(h: String?): String =
        text(h)?.replace(Regex("\\s+"), " ")?.filter { !it.isISOControl() }?.trim()?.take(ANNOUNCE_MAX).orEmpty()

    /**
     * A link (`support-url`, `profile-web-page-url`), kept only if it opens a web page or a Telegram chat,
     * never a file, another app's intent or a script.
     */
    fun link(h: String?): String {
        val u = h?.trim()?.takeIf { it.isNotEmpty() && it.length <= 512 } ?: return ""
        return when (u.substringBefore(':').lowercase()) {
            "https", "http" -> u.toHttpUrlOrNull()?.toString().orEmpty()
            "tg" -> u.takeIf { Regex("^tg://[A-Za-z0-9_?=&./%-]+$").matches(it) }.orEmpty()
            else -> ""
        }
    }
}
