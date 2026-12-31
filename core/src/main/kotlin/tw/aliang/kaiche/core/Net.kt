package tw.aliang.kaiche.core

import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

/** [retryAfterS] is the server's Retry-After in seconds, when it sent one. */
class HttpError(val code: Int, msg: String, val retryAfterS: Long? = null) : Exception(msg)

object Net {
    fun enc(s: String): String = URLEncoder.encode(s, "UTF-8")

    fun get(url: String, headers: Map<String, String> = emptyMap(), timeoutMs: Int = 20000): String =
        request(url, "GET", null, headers, timeoutMs)

    fun postForm(url: String, form: Map<String, String>, timeoutMs: Int = 20000): String =
        request(url, "POST", form.entries.joinToString("&") { enc(it.key) + "=" + enc(it.value) },
            mapOf("Content-Type" to "application/x-www-form-urlencoded"), timeoutMs)

    private fun request(url: String, method: String, body: String?, headers: Map<String, String>, timeoutMs: Int): String {
        var u = URL(url)
        repeat(5) {
            val c = u.openConnection() as HttpURLConnection
            c.requestMethod = method
            c.connectTimeout = timeoutMs; c.readTimeout = timeoutMs * 2
            c.instanceFollowRedirects = false
            c.setRequestProperty("User-Agent", "KaicheApp/1.1")
            for ((k, v) in headers) c.setRequestProperty(k, v)
            if (body != null) { c.doOutput = true; c.outputStream.use { it.write(body.toByteArray()) } }
            val code = c.responseCode
            if (code in 300..399) {
                val loc = c.getHeaderField("Location"); c.disconnect()
                if (loc == null) throw HttpError(code, "redirect")
                u = URL(u, loc); return@repeat
            }
            val retry = c.getHeaderField("Retry-After")
            val stream = if (code >= 400) c.errorStream else c.inputStream
            val bytes = stream?.use { s -> val b = ByteArrayOutputStream(); s.copyTo(b); b.toByteArray() } ?: ByteArray(0)
            c.disconnect()
            val text = String(bytes, Charsets.UTF_8)
            if (code >= 400) throw HttpError(code, "HTTP $code ${text.take(200)}", retry?.trim()?.toLongOrNull())
            return text
        }
        throw HttpError(0, "too many redirects")
    }
}
