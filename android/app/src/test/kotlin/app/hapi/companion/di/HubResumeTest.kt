package app.hapi.companion.di

import android.app.Application
import android.os.Looper
import app.hapi.data.auth.AuthEvents
import app.hapi.data.auth.InMemoryCredentialStore
import java.net.InetAddress
import java.net.Socket
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import javax.net.SocketFactory
import kotlin.test.*
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class HubResumeTest {
    /** Observe which thread actually closes an idle pooled socket. No external Hub. */
    private class ObservedSockets : SocketFactory() {
        val closedBy = AtomicReference<Thread?>()
        val closing = CountDownLatch(1)
        val release = CountDownLatch(1)
        val closed = CountDownLatch(1)
        override fun createSocket(): Socket = object : Socket() {
            override fun close() {
                closedBy.compareAndSet(null, Thread.currentThread())
                closing.countDown()
                release.await(3, TimeUnit.SECONDS)
                super.close()
                closed.countDown()
            }
        }
        override fun createSocket(host: String, port: Int) = error("unexpected overload")
        override fun createSocket(host: InetAddress, port: Int) = error("unexpected overload")
        override fun createSocket(host: String, port: Int, local: InetAddress, localPort: Int) = error("unexpected overload")
        override fun createSocket(host: InetAddress, port: Int, local: InetAddress, localPort: Int) = error("unexpected overload")
    }

    @Test fun onlyLongResumeEvictsAndNeverClosesASocketOnTheUiThread() {
        var clock = 0L
        val main = Looper.getMainLooper().thread
        assertSame(main, Thread.currentThread())
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setBody("ok"))
            HubGraph("https://example.invalid", InMemoryCredentialStore(), AuthEvents { _, _ -> },
                RuntimeEnvironment.getApplication(), nowMs = { clock }).use { hub ->
                val pool = hub.terminalHttpClient.connectionPool
                val sockets = ObservedSockets()
                val client = OkHttpClient.Builder().connectionPool(pool).socketFactory(sockets).build()
                val request = Request.Builder().url(server.url("/")).build()
                runBlocking(kotlinx.coroutines.Dispatchers.IO) {
                    client.newCall(request).execute().use { assertEquals("ok", it.body!!.string()) }
                }
                assertEquals(1, pool.idleConnectionCount())
                hub.setLifecycleForeground(false)
                clock += 30_000
                hub.setLifecycleForeground(true)
                assertEquals(1, pool.idleConnectionCount())
                hub.setLifecycleForeground(false)
                clock += 30_001
                hub.setLifecycleForeground(true)
                try {
                    assertTrue(sockets.closing.await(3, TimeUnit.SECONDS))
                    assertNotSame(main, sockets.closedBy.get(), "Resume closed a pooled socket on the main thread")
                    assertFalse(hub.lifecycleForeground.value)
                    // A rapid second switch must not wake the stale connection pool.
                    hub.setLifecycleForeground(false)
                    clock += 100
                    hub.setLifecycleForeground(true)
                    assertFalse(hub.lifecycleForeground.value)
                } finally {
                    sockets.release.countDown()
                }
                assertTrue(sockets.closed.await(3, TimeUnit.SECONDS))
                runBlocking { withTimeout(3000) { hub.lifecycleForeground.first { it } } }
                assertEquals(0, pool.idleConnectionCount())
            }
        }
    }
}
