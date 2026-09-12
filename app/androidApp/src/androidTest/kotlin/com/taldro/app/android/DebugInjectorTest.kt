package com.taldro.app.android

import android.content.Intent
import android.net.Uri
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.taldro.app.android.debug.DebugGraph
import com.taldro.app.android.debug.DebugScanReceiver
import com.taldro.app.scan.ScanSource
import com.taldro.app.scan.ScannedTag
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import kotlin.system.measureTimeMillis

@RunWith(AndroidJUnit4::class)
class DebugInjectorTest {
    private val context = ApplicationProvider.getApplicationContext<TaldroApplication>()

    /** Subscribes first, then acts, so nothing races the replay-less SharedFlow. */
    private fun nextTag(act: () -> Unit): ScannedTag =
        runBlocking {
            val received = async { withTimeout(TIMEOUT_MS) { DebugGraph.injector.tags.first() } }
            yield()
            act()
            received.await()
        }

    /** `delayMs` goes in as its own runtime type, the way `am --el` / `--ei` / `--es` produce the extra. */
    private fun broadcast(
        tag: String,
        source: String? = null,
        delayMs: Any? = null,
    ) {
        val intent =
            Intent(DebugScanReceiver.ACTION)
                .setPackage(context.packageName)
                .putExtra(DebugScanReceiver.EXTRA_TAG, tag)
        if (source != null) intent.putExtra(DebugScanReceiver.EXTRA_SOURCE, source)
        when (delayMs) {
            null -> Unit
            is Long -> intent.putExtra(DebugScanReceiver.EXTRA_DELAY_MS, delayMs)
            is Int -> intent.putExtra(DebugScanReceiver.EXTRA_DELAY_MS, delayMs)
            is String -> intent.putExtra(DebugScanReceiver.EXTRA_DELAY_MS, delayMs)
            else -> error("delay_ms must be a Long, an Int or a String, was ${delayMs::class}")
        }
        context.sendBroadcast(intent)
    }

    private fun openLink(uri: String) {
        context.startActivity(
            Intent(Intent.ACTION_VIEW, Uri.parse(uri)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        )
    }

    @Test
    fun broadcastEmitsThroughTheInjector() {
        val tag = nextTag { broadcast("e2e-item-a") }
        assertEquals("e2e-item-a", tag.value)
        assertEquals(ScanSource.NFC, tag.source)
    }

    @Test
    fun broadcastLowerCasesAnNfcUidAndKeepsAQrPayload() {
        assertEquals("04a1b2c3", nextTag { broadcast("04A1B2C3") }.value)
        val qr = nextTag { broadcast("TALDRO/e2e?run=X", source = "qr") }
        assertEquals("TALDRO/e2e?run=X", qr.value)
        assertEquals(ScanSource.QR, qr.source)
    }

    @Test
    fun delayMsPostponesTheEmission() {
        val elapsed = measureTimeMillis { nextTag { broadcast("e2e-item-a", delayMs = 400L) } }
        assertTrue("emitted after ${elapsed}ms, expected the 400ms delay", elapsed >= 350)
    }

    /** `am` gives no way to pass a long through some shells, so `--es delay_ms 400` has to work too (spec 9.2). */
    @Test
    fun delayMsAsAStringExtraPostponesTheEmission() {
        val elapsed = measureTimeMillis { nextTag { broadcast("e2e-item-a", delayMs = "400") } }
        assertTrue("emitted after ${elapsed}ms, expected the 400ms delay", elapsed >= 350)
    }

    /** `--ei delay_ms 400` writes an int extra; reading it must not fall back to an undelayed 0. */
    @Test
    fun delayMsAsAnIntExtraPostponesTheEmission() {
        val elapsed = measureTimeMillis { nextTag { broadcast("e2e-item-a", delayMs = 400) } }
        assertTrue("emitted after ${elapsed}ms, expected the 400ms delay", elapsed >= 350)
    }

    @Test
    fun deepLinkEmitsThroughTheInjector() {
        val tag = nextTag { openLink("taldro-debug://scan?tag=e2e-box-a") }
        assertEquals("e2e-box-a", tag.value)
        assertEquals(ScanSource.NFC, tag.source)
    }

    @Test
    fun deepLinkCarriesSourceAndPercentEncodedPayloads() {
        val tag = nextTag { openLink("taldro-debug://scan?tag=TALDRO%2Fe2e%3Frun%3D1&source=qr&delay_ms=0") }
        assertEquals("TALDRO/e2e?run=1", tag.value)
        assertEquals(ScanSource.QR, tag.source)
    }

    @Test
    fun broadcastReachesTheInjectorWhileANonScanRouteIsOnTop() {
        // A cleared launch opens SignIn (task 3), the only non-Scan route this task's base has. Arming is app-scoped
        // (7.1) and the injector emits whether or not anything armed it, so the tag must still arrive.
        ActivityScenario.launch(MainActivity::class.java).use {
            val tag = nextTag { broadcast("e2e-box-b") }
            assertEquals("e2e-box-b", tag.value)
        }
    }

    private companion object {
        const val TIMEOUT_MS = 5_000L
    }
}
