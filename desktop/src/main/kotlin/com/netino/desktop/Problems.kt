package com.netino.desktop

import java.io.InterruptedIOException
import java.net.BindException
import java.net.ConnectException
import java.net.NoRouteToHostException
import java.net.SocketException
import java.net.UnknownHostException
import javax.net.ssl.SSLException

/** What went wrong, in the user's language: Java's own messages are English and say little to most people. */
object Problems {
    /** An answer from a server other than "here it is". */
    class Http(val code: Int) : Exception("HTTP $code")

    fun text(e: Throwable): String = when (e) {
        is UnknownHostException -> L.t("نشانی سرور پیدا نشد؛ اینترنت یا DNS را بررسی کنید", "The server's address wasn't found; check the internet or DNS")
        is InterruptedIOException -> L.t("پاسخی نیامد؛ اینترنت کند یا بسته است", "No answer in time; the internet is slow or blocked")
        is BindException -> L.t("درگاه محلی را برنامهٔ دیگری گرفته است", "Another program is using the local port")
        is ConnectException, is NoRouteToHostException -> L.t("به سرور وصل نشد", "Couldn't reach the server")
        is SSLException, is SocketException -> L.t("ارتباط با سرور قطع شد؛ شاید این شبکه آن را بسته است", "The connection to the server was cut; this network may be blocking it")
        is Http -> L.t("سرور پاسخ نداد (کد ${e.code})", "The server refused (code ${e.code})")
        else -> e.message?.takeIf { it.isNotBlank() } ?: e.javaClass.simpleName
    }
}
