package com.netino.desktop

import com.sun.jna.platform.win32.Advapi32
import com.sun.jna.platform.win32.Kernel32
import com.sun.jna.platform.win32.WinNT
import com.sun.jna.ptr.IntByReference
import java.awt.ComponentOrientation
import javax.swing.JOptionPane
import javax.swing.UIManager

/**
 * Netino on Windows always runs as administrator, so the full tunnel and the kill switch work without a restart.
 *
 * It asks for the rights itself when it starts, instead of a "requireAdministrator" manifest: Windows never starts
 * such a program from the Run key ("Start with Windows" of older versions), and a manifest can't leave out the
 * accounts described at [needed].
 */
object Elevation {
    /** TOKEN_ELEVATION_TYPE: what Windows made of this process's rights. */
    enum class Token { DEFAULT, FULL, LIMITED }

    /**
     * Only for an administrator's account running with ordinary rights ([Token.LIMITED]). A standard account
     * ([Token.DEFAULT]) would need another person's password, and Netino would then run as that person: without this
     * account's servers and settings, and changing the wrong account's proxy. There it opens as before, and asks
     * when the full tunnel is chosen.
     */
    fun needed(windows: Boolean, elevated: Boolean, installed: Boolean, token: Token?): Boolean =
        windows && !elevated && installed && token == Token.LIMITED

    fun token(): Token? = runCatching {
        val h = WinNT.HANDLEByReference()
        check(Advapi32.INSTANCE.OpenProcessToken(Kernel32.INSTANCE.GetCurrentProcess(), WinNT.TOKEN_QUERY, h))
        try {
            val value = WinNT.TOKEN_ELEVATION()   // one DWORD, as TokenElevationType is
            check(Advapi32.INSTANCE.GetTokenInformation(h.value, WinNT.TOKEN_INFORMATION_CLASS.TokenElevationType, value, value.size(), IntByReference()))
            Token.entries[value.TokenIsElevated - 1]
        } finally { Kernel32.INSTANCE.CloseHandle(h.value) }
    }.getOrNull()

    /**
     * True if this process may go on. Otherwise Netino was started again as administrator with the same [args], or
     * the user closed it after refusing Windows' prompt, and this process has to end.
     */
    fun ensure(args: Array<String>): Boolean {
        if (!needed(Win.isWindows, Win.isAdmin, Win.launcher != null, if (Win.isWindows && !Win.isAdmin) token() else null)) return true
        // --restarted: the new one waits for this one to let go of the single-instance lock
        val again = (args.toList() + "--restarted").distinct().joinToString(" ") { "\"$it\"" }
        while (!Win.restartElevated(again)) if (!askAgain()) return false
        return false
    }

    private fun askAgain(): Boolean {
        runCatching { UIManager.setLookAndFeel(UIManager.getSystemLookAndFeelClassName()) }
        val again = L.t("دوباره", "Try again")
        val pane = JOptionPane(
            L.t("نتینو با دسترسی ادمین باز می‌شود تا تونل کامل همیشه کار کند.\nدر پنجرهٔ ویندوز «Yes» را بزنید.",
                "Netino opens as administrator so that the full tunnel always works.\nPress \"Yes\" in Windows' prompt."),
            JOptionPane.INFORMATION_MESSAGE, JOptionPane.DEFAULT_OPTION, null, arrayOf(again, L.t("بستن", "Close")), again)
        if (Prefs.faFlow.value) pane.applyComponentOrientation(ComponentOrientation.RIGHT_TO_LEFT)
        pane.createDialog(L.t("نتینو", "Netino")).apply { isAlwaysOnTop = true; isVisible = true; dispose() }
        return pane.value == again
    }
}
