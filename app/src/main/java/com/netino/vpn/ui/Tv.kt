package com.netino.vpn.ui

import android.app.UiModeManager
import android.content.Context
import android.content.pm.PackageManager
import android.content.res.Configuration
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.unit.dp

/**
 * Android TV (and TV boxes / sticks): the same APK, driven by a remote's D-pad instead of touch.
 * What changes there: the tabs move to a rail on the side, home splits into two columns, focus is drawn clearly,
 * the content keeps clear of the screen's edges, and servers can be sent from a phone (no camera, no clipboard).
 */
object Tv {
    fun isTv(ctx: Context): Boolean {
        val ui = ctx.getSystemService(Context.UI_MODE_SERVICE) as? UiModeManager
        if (ui?.currentModeType == Configuration.UI_MODE_TYPE_TELEVISION) return true
        val pm = ctx.packageManager
        // Some boxes don't report TV mode, but have the TV launcher and no touch screen
        return pm.hasSystemFeature(PackageManager.FEATURE_LEANBACK) && !pm.hasSystemFeature(PackageManager.FEATURE_TOUCHSCREEN)
    }

    /** A camera to scan QR codes with (most TVs have none). */
    fun hasCamera(ctx: Context) = ctx.packageManager.hasSystemFeature(PackageManager.FEATURE_CAMERA_ANY)

    /** Android TV's guidance: keep everything 48dp from the sides and 27dp from the top and bottom (older TVs crop the edges). */
    val Overscan = PaddingValues(horizontal = 48.dp, vertical = 27.dp)
}

/** True on a TV; set once by [AppTheme]. */
val LocalTv = staticCompositionLocalOf { false }

/** Wide enough (TV, tablet on its side) for the tabs on a side rail and home in two columns. */
@Composable
@ReadOnlyComposable
fun isWideLayout(): Boolean {
    val c = LocalConfiguration.current
    return LocalTv.current || (c.screenWidthDp >= 840 && c.screenWidthDp > c.screenHeightDp)
}
