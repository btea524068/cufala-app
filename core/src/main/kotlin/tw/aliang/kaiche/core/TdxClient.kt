package tw.aliang.kaiche.core

/** Thrown instead of calling TDX while it has told us to slow down. */
class RateLimited(val until: Long) : Exception("rate limited")
/** The TDX sign-in (token) was refused: the Client Id / Secret are wrong. */
class BadKey(val code: Int) : Exception("bad key $code")

/** Where the TDX sign-in is kept between app starts (the app uses its settings storage). */
interface TokenStore { var token: String; var tokenFor: String; var tokenExp: Long }

class MemTokenStore : TokenStore { override var token = ""; override var tokenFor = ""; override var tokenExp = 0L }

object Keys {
    /** Pasted keys often carry spaces, line breaks or invisible characters; none of those belong in a key. */
    fun clean(s: String): String = s.replace(Regex("[\\s\\u00A0\\u200B-\\u200D\\u2060\\uFEFF]"), "")
}

/**
 * Talks to TDX the way TDX asks: one call at a time and at least [gapMs] apart, the sign-in (token, valid
 * about a day) kept and reused, and after "too many requests" (429) a pause of the server's Retry-After,
 * or 1, 2, 4 … up to 15 minutes, during which nothing is sent at all.
 */
class TdxClient(
    private val store: TokenStore,
    private val authUrl: String = AUTH,
    private val apiBase: String = API,
    private val gapMs: Long = 1500,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private val lock = Object()
    private var lastCall = 0L
    @Volatile var blockedUntil = 0L
        private set
    private var backoffMin = 1L

    private fun <T> gate(f: () -> T): T = synchronized(lock) {
        val now = clock()
        if (now < blockedUntil) throw RateLimited(blockedUntil)
        val wait = gapMs - (System.currentTimeMillis() - lastCall)
        if (wait > 0) Thread.sleep(wait)
        try { val r = f(); backoffMin = 1; r }
        catch (e: HttpError) {
            if (e.code == 429) {
                val sec = e.retryAfterS?.coerceIn(10, 3600) ?: (backoffMin * 60)
                blockedUntil = clock() + sec * 1000
                backoffMin = minOf(backoffMin * 2, 15)
                throw RateLimited(blockedUntil)
            }
            throw e
        } finally { lastCall = System.currentTimeMillis() }
    }

    private fun keyId(id: String, secret: String) = (id + "\u0000" + secret).hashCode().toString()

    private fun token(id: String, secret: String): String {
        val kid = keyId(id, secret)
        if (store.token.isNotEmpty() && store.tokenFor == kid && clock() < store.tokenExp) return store.token
        val text = try {
            gate { Net.postForm(authUrl, mapOf("grant_type" to "client_credentials", "client_id" to id, "client_secret" to secret)) }
        } catch (e: HttpError) { if (e.code in 400..401) throw BadKey(e.code) else throw e }
        val t = Regex("\"access_token\"\\s*:\\s*\"([^\"]+)\"").find(text)?.groupValues?.get(1) ?: throw HttpError(0, "sign-in answer has no token")
        val exp = Regex("\"expires_in\"\\s*:\\s*(\\d+)").find(text)?.groupValues?.get(1)?.toLongOrNull() ?: 3600
        store.token = t; store.tokenFor = kid; store.tokenExp = clock() + (exp - 300).coerceAtLeast(60) * 1000
        return t
    }

    /** GET [path] (under api/basic/) with the key; signs in again once if TDX says the sign-in ran out. */
    fun get(id: String, secret: String, path: String, timeoutMs: Int = 30000): String {
        val url = apiBase + path + (if (path.contains("?")) "&" else "?") + "%24format=JSON"
        // sign in first (its own spaced-out call), then the data call
        val tok = token(id, secret)
        return try { gate { Net.get(url, mapOf("Authorization" to "Bearer $tok"), timeoutMs) } }
        catch (e: HttpError) {
            if (e.code == 401) {
                store.token = ""
                val again = token(id, secret)
                gate { Net.get(url, mapOf("Authorization" to "Bearer $again"), timeoutMs) }
            } else throw e
        }
    }

    companion object {
        const val AUTH = "https://tdx.transportdata.tw/auth/realms/TDXConnect/protocol/openid-connect/token"
        const val API = "https://tdx.transportdata.tw/api/basic/"
    }
}
