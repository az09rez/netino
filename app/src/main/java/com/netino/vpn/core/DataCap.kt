package com.netino.vpn.core

import com.netino.vpn.data.AppSettings
import com.netino.vpn.data.CapPeriod
import com.netino.vpn.data.DailyUsage

/**
 * The user's own limit on data through the VPN, per day or month: a warning at 80 %, another at 100 %, and (if
 * chosen) a disconnect there. Pure, so both apps share it and it can be tested.
 */
object DataCap {
    const val WARN = 80
    const val FULL = 100

    /** [used] of [cap] bytes this period. */
    data class Status(val used: Long, val cap: Long) {
        val fraction get() = if (cap <= 0) 0f else (used.toDouble() / cap).toFloat()
        val level get() = when {
            cap <= 0 -> 0
            used >= cap -> FULL
            used >= cap / 100 * WARN -> WARN
            else -> 0
        }
    }

    /** The current period: the day ("2026-12-23") or its month ("2026-12"). */
    private fun key(s: AppSettings, day: String) = if (s.capPeriod == CapPeriod.DAY) day else day.take(7)

    /** Where the cap stands on [day] ("yyyy-MM-dd"), or null when there is none. */
    fun status(s: AppSettings, usage: List<DailyUsage>, day: String): Status? {
        if (s.capPeriod == CapPeriod.OFF || s.capMb <= 0) return null
        val k = key(s, day)
        return Status(usage.filter { it.day.startsWith(k) }.sumOf { it.rx + it.tx }, s.capMb * 1024 * 1024)
    }

    /**
     * The warning due now, as (level, the value to store in [AppSettings.capNotified]), or null. Each level comes
     * once per period, so someone who connects again after the cap is not cut off a second time.
     */
    fun due(s: AppSettings, usage: List<DailyUsage>, day: String): Pair<Int, String>? {
        val level = status(s, usage, day)?.level ?: return null
        if (level == 0) return null
        val k = key(s, day)
        val told = if (s.capNotified.startsWith("$k:")) s.capNotified.substringAfterLast(':').toIntOrNull() ?: 0 else 0
        return if (level > told) level to "$k:$level" else null
    }

    /** Connecting on its own (an app opened, quiet hours over, mobile data) must not go past a cap that disconnects. */
    fun blocksAuto(s: AppSettings, usage: List<DailyUsage>, day: String) =
        s.capDisconnect && status(s, usage, day)?.level == FULL

    /** What was typed as a cap in GB, in MB: "1.5", "۱٫۵" and "1,5" alike; null if it isn't a usable number. */
    fun parseGb(text: String): Long? {
        val t = text.trim().map { c ->
            when (c) { in '۰'..'۹' -> '0' + (c - '۰'); in '٠'..'٩' -> '0' + (c - '٠'); '٫', ',', '/' -> '.'; else -> c }
        }.joinToString("")
        return t.toDoubleOrNull()?.takeIf { it.isFinite() && it > 0 && it <= 100_000 }?.let { Math.round(it * 1024).coerceAtLeast(1) }
    }

    /** A cap in MB as GB, without a useless ".0". */
    fun gbText(mb: Long): String = "%.2f".format(java.util.Locale.US, mb / 1024.0).trimEnd('0').trimEnd('.')
}
