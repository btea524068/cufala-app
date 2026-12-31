package tw.aliang.kaiche.core

import com.sun.net.httpserver.HttpServer
import java.net.InetSocketAddress
import org.junit.After
import org.junit.Assert.*
import org.junit.Test

inline fun <reified T : Throwable> assertFailsWith(f: () -> Unit): T {
    try { f() } catch (e: Throwable) { if (e is T) return e; throw AssertionError("expected ${T::class.simpleName} but got $e") }
    throw AssertionError("expected ${T::class.simpleName}")
}

/** Runs the real network code against a pretend TDX on this computer. */
class TdxClientTest {
    var mode = "ok"          // ok | bad | 429 | 429noretry | expire
    var tokenCalls = 0; var dataCalls = 0; var issued = 0
    lateinit var srv: HttpServer
    var now = 1_000_000L

    private fun start(): Pair<String, String> {
        srv = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        srv.createContext("/token") { ex ->
            tokenCalls++
            val body = ex.requestBody.readBytes().toString(Charsets.UTF_8)
            val (code, text) = if (mode == "bad" || !body.contains("client_secret=good")) 401 to "{\"error\":\"invalid_client\"}"
                else { issued++; 200 to "{\"access_token\":\"T$issued\",\"expires_in\":86400}" }
            val b = text.toByteArray(); ex.sendResponseHeaders(code, b.size.toLong()); ex.responseBody.use { it.write(b) }
        }
        srv.createContext("/api/") { ex ->
            dataCalls++
            val auth = ex.requestHeaders.getFirst("Authorization") ?: ""
            val (code, text) = when {
                mode == "429" -> { ex.responseHeaders.add("Retry-After", "120"); 429 to "{\"message\":\"API rate limit exceeded\"}" }
                mode == "429noretry" -> 429 to "{}"
                mode == "expire" && auth == "Bearer T1" -> 401 to "{}"
                auth.startsWith("Bearer T") -> 200 to "[{\"ok\":1}]"
                else -> 401 to "{}"
            }
            val b = text.toByteArray(); ex.sendResponseHeaders(code, b.size.toLong()); ex.responseBody.use { it.write(b) }
        }
        srv.start()
        val base = "http://127.0.0.1:${srv.address.port}"
        return "$base/token" to "$base/api/"
    }

    private fun client(store: TokenStore = MemTokenStore(), gap: Long = 0): TdxClient {
        val (a, b) = start(); return TdxClient(store, a, b, gap) { now }
    }

    @After fun stop() { if (::srv.isInitialized) srv.stop(0) }

    @Test fun goodKeySignsInOnce() {
        val store = MemTokenStore(); val c = client(store)
        repeat(5) { assertEquals("[{\"ok\":1}]", c.get("id", "good", "v1/x")) }
        assertEquals("one sign-in for many calls", 1, tokenCalls); assertEquals(5, dataCalls)
        // the app restarts: the kept sign-in is reused, no new sign-in
        val c2 = TdxClient(store, "http://127.0.0.1:${srv.address.port}/token", "http://127.0.0.1:${srv.address.port}/api/", 0) { now }
        c2.get("id", "good", "v1/x"); assertEquals(1, tokenCalls)
        // a different key signs in again
        c2.get("id2", "good", "v1/x"); assertEquals(2, tokenCalls)
        println("TDX good key: 7 calls, 2 sign-ins")
    }

    @Test fun wrongKeySaysSo() {
        val c = client()
        assertFailsWith<BadKey> { c.get("id", "wrong", "v1/x") }
        assertEquals(0, dataCalls)
    }

    @Test fun tooManyRequestsPausesWithRetryAfter() {
        val c = client(); mode = "429"
        val e = assertFailsWith<RateLimited> { c.get("id", "good", "v1/x") }
        assertEquals(now + 120_000, e.until)
        val before = dataCalls; val tokBefore = tokenCalls
        now += 60_000
        assertFailsWith<RateLimited> { c.get("id", "good", "v1/x") }
        assertEquals("nothing sent while paused", before, dataCalls); assertEquals(tokBefore, tokenCalls)
        mode = "ok"; now += 61_000
        assertEquals("[{\"ok\":1}]", c.get("id", "good", "v1/x"))
        println("TDX 429: paused 120 s as told, sent nothing meanwhile, then worked")
    }

    @Test fun tooManyRequestsBacksOffDoubling() {
        val c = client(); mode = "429noretry"
        val waits = ArrayList<Long>()
        repeat(6) {
            val e = assertFailsWith<RateLimited> { c.get("id", "good", "v1/x") }
            waits += (e.until - now) / 60_000; now = e.until
        }
        assertEquals(listOf(1L, 2L, 4L, 8L, 15L, 15L), waits)
        mode = "ok"; c.get("id", "good", "v1/x")
        mode = "429noretry"; val e = assertFailsWith<RateLimited> { c.get("id", "good", "v1/x") }
        assertEquals("after a success the pause starts from 1 minute again", 60_000L, e.until - now)
        println("TDX backoff minutes: $waits")
    }

    @Test fun expiredSignInRenewsOnce() {
        val c = client(); c.get("id", "good", "v1/x")
        mode = "expire"
        assertEquals("[{\"ok\":1}]", c.get("id", "good", "v1/x"))
        assertEquals(2, tokenCalls)
    }

    @Test fun callsAreSpacedOut() {
        val c = client(gap = 300)
        val t0 = System.currentTimeMillis()
        repeat(3) { c.get("id", "good", "v1/x") }
        // sign-in + 3 calls = 4 calls, 3 gaps
        assertTrue(System.currentTimeMillis() - t0 >= 900)
    }

    @Test fun pastedKeysAreCleaned() {
        assertEquals("abc-123", Keys.clean(" abc-\u200B123\n"))
        assertEquals("CWA-1234", Keys.clean("CWA-1234\u00A0\uFEFF "))
    }
}
