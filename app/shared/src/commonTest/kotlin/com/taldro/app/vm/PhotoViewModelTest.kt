package com.taldro.app.vm

import com.taldro.app.fake.FakeTaldroServer
import com.taldro.app.fake.TestGraph
import com.taldro.app.fake.seedInventory
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.io.encoding.Base64
import kotlin.io.encoding.ExperimentalEncodingApi
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PhotoViewModelTest {
    /** Called with the edge before every compression, so a test can read the state between the two attempts. */
    private var onCompress: (Int) -> Unit = {}

    /** The compressor seam records its arguments in the bytes, so a recorded body says how it was compressed. */
    private val markerCompressor: suspend (ByteArray, Int, Int) -> ByteArray = { bytes, edge, quality ->
        onCompress(edge)
        "$edge:$quality:${bytes.decodeToString()}".encodeToByteArray()
    }

    private fun photoTest(body: suspend TestScope.(TestGraph, String) -> Unit) =
        runTest {
            Dispatchers.setMain(StandardTestDispatcher(testScheduler))
            try {
                val graph = TestGraph(scheduler = testScheduler)
                val owner = graph.server.addUser("owner@taldro.test")
                val seeded = graph.server.seedInventory(owner)
                graph.signedIn(owner, seeded.inventory.id)
                advanceUntilIdle()
                body(graph, seeded.itemA.id)
            } finally {
                Dispatchers.resetMain()
            }
        }

    private fun viewModelFor(
        graph: TestGraph,
        itemId: String,
        capture: Boolean,
    ) = PhotoViewModel(
        itemId = itemId,
        capture = capture,
        items = graph.items,
        cache = graph.cache,
        active = graph.active,
        haptics = graph.haptics,
        compress = markerCompressor,
    )

    @OptIn(ExperimentalEncodingApi::class)
    private fun sentImage(recorded: FakeTaldroServer.Recorded): String {
        val image = recorded.body!!.jsonObject["image"]!!.jsonObject
        assertEquals("image/jpeg", image["mime"]!!.jsonPrimitive.content)
        return Base64.decode(image["base64"]!!.jsonPrimitive.content).decodeToString()
    }

    @Test
    fun confirmUploadsTheCompressedCaptureWithOnePatch() =
        photoTest { graph, itemId ->
            val vm = viewModelFor(graph, itemId, capture = true)
            advanceUntilIdle()
            graph.server.clearRequests()

            vm.captured("raw".encodeToByteArray())
            // `captured` normalises before it sets `pending`, so the compression runs here, not at Confirm.
            advanceUntilIdle()
            vm.confirm()
            advanceUntilIdle()

            val patches = graph.server.requests.filter { it.method == "PATCH" }
            assertEquals(1, patches.size)
            assertEquals("2048:85:raw", sentImage(patches[0]))
            assertNull(vm.state.value.error)
            assertNull(vm.state.value.pending)
            assertFalse(vm.state.value.capturing)
            assertFalse(vm.state.value.busy)
        }

    @Test
    fun aPayloadTooLargeIsRetriedOnceAtASmallerEdge() =
        photoTest { graph, itemId ->
            val vm = viewModelFor(graph, itemId, capture = true)
            advanceUntilIdle()
            graph.server.clearRequests()
            graph.server.fail("PATCH", "/inventories/", 413, "payload_too_large", times = 1)

            // The seam runs between the 413 and the second PATCH, so it observes the in-flight banner (6.7).
            var whileRetrying: String? = null
            onCompress = { edge ->
                if (edge == PhotoViewModel.RETRY_MAX_EDGE) whileRetrying = vm.state.value.errorMessage
            }

            vm.captured("raw".encodeToByteArray())
            // `captured` normalises before it sets `pending`, so the compression runs here, not at Confirm.
            advanceUntilIdle()
            vm.confirm()
            advanceUntilIdle()

            val patches = graph.server.requests.filter { it.method == "PATCH" }
            assertEquals(2, patches.size)
            assertEquals("2048:85:raw", sentImage(patches[0]))
            // The retry re-compresses what was already sent once: a re-encode of a JPEG, on purpose.
            assertEquals("1536:70:2048:85:raw", sentImage(patches[1]))
            assertEquals(PhotoViewModel.MESSAGE_TOO_LARGE_RETRY, whileRetrying)
            assertNull(vm.state.value.error)
            // The banner the retry raised is gone once the retry lands: only a failure leaves one behind.
            assertNull(vm.state.value.errorMessage)
            assertFalse(vm.state.value.capturing)
        }

    @Test
    fun aSecondPayloadTooLargeStopsAndKeepsTheCapture() =
        photoTest { graph, itemId ->
            val vm = viewModelFor(graph, itemId, capture = true)
            advanceUntilIdle()
            graph.server.clearRequests()
            graph.server.fail("PATCH", "/inventories/", 413, "payload_too_large", times = 2)

            vm.captured("raw".encodeToByteArray())
            // `captured` normalises before it sets `pending`, so the compression runs here, not at Confirm.
            advanceUntilIdle()
            vm.confirm()
            advanceUntilIdle()

            assertEquals(2, graph.server.requests.count { it.method == "PATCH" })
            assertEquals(
                "payload_too_large",
                vm.state.value.error
                    ?.code,
            )
            assertEquals(PhotoViewModel.MESSAGE_TOO_LARGE, vm.state.value.errorMessage)
            assertTrue(vm.state.value.capturing)
            assertEquals(
                "2048:85:raw",
                vm.state.value.pending
                    ?.decodeToString(),
            )
            assertFalse(vm.state.value.busy)
        }

    @Test
    fun anUnsupportedMediaTypeIsNotRetriedAndNamesTheFormat() =
        photoTest { graph, itemId ->
            val vm = viewModelFor(graph, itemId, capture = true)
            advanceUntilIdle()
            graph.server.clearRequests()
            graph.server.fail("PATCH", "/inventories/", 415, "unsupported_media_type", times = 1)

            vm.captured("raw".encodeToByteArray())
            // `captured` normalises before it sets `pending`, so the compression runs here, not at Confirm.
            advanceUntilIdle()
            vm.confirm()
            advanceUntilIdle()

            assertEquals(1, graph.server.requests.count { it.method == "PATCH" })
            assertEquals(
                "unsupported_media_type",
                vm.state.value.error
                    ?.code,
            )
            assertEquals(PhotoViewModel.MESSAGE_UNSUPPORTED, vm.state.value.errorMessage)
        }

    @Test
    fun deleteSendsImageAsAnExplicitJsonNull() =
        photoTest { graph, itemId ->
            val vm = viewModelFor(graph, itemId, capture = false)
            advanceUntilIdle()
            graph.server.clearRequests()

            vm.delete()
            advanceUntilIdle()

            val patch = graph.server.requests.single { it.method == "PATCH" }
            val body = patch.body!!.jsonObject
            assertEquals(setOf("image"), body.keys)
            assertEquals(JsonNull, body["image"])
            assertNull(vm.state.value.error)
        }

    @Test
    fun aCancelledCaptureChangesNothing() =
        photoTest { graph, itemId ->
            val vm = viewModelFor(graph, itemId, capture = true)
            advanceUntilIdle()
            graph.server.clearRequests()

            vm.captured(null)
            advanceUntilIdle()
            vm.confirm()
            advanceUntilIdle()

            assertEquals(0, graph.server.requests.count { it.method == "PATCH" })
            assertTrue(vm.state.value.capturing)
            assertNull(vm.state.value.pending)
        }

    /**
     * The regression behind the sideways preview: a CameraX JPEG is landscape pixels plus an EXIF rotation,
     * and the common preview decoder ignores EXIF. Normalising at Confirm meant the bytes on screen and the
     * bytes on the wire were different images. They must now be the same object.
     */
    @Test
    fun thePreviewShowsExactlyTheBytesThatAreSent() =
        photoTest { graph, itemId ->
            val vm = viewModelFor(graph, itemId, capture = true)
            advanceUntilIdle()
            graph.server.clearRequests()

            vm.captured("raw".encodeToByteArray())
            advanceUntilIdle()
            val previewed = vm.state.value.pending
            assertEquals("2048:85:raw", previewed?.decodeToString())

            vm.confirm()
            advanceUntilIdle()

            val patch = graph.server.requests.single { it.method == "PATCH" }
            assertEquals(previewed?.decodeToString(), sentImage(patch))
        }

    /** A refusal from the camera is not a cancellation: it names a code, and the shutter stays. */
    @Test
    fun aRefusedCaptureShowsAnErrorCodeAndSendsNothing() =
        photoTest { graph, itemId ->
            val vm = viewModelFor(graph, itemId, capture = true)
            advanceUntilIdle()
            graph.server.clearRequests()

            vm.captureFailed(IllegalStateException("camera is in use"))
            advanceUntilIdle()

            assertEquals(0, graph.server.requests.count { it.method == "PATCH" })
            assertEquals(PhotoViewModel.ERROR_CODE_CAPTURE, vm.state.value.errorCode)
            assertEquals(PhotoViewModel.MESSAGE_CAPTURE_FAILED, vm.state.value.errorMessage)
            assertNull(vm.state.value.error)
            assertNull(vm.state.value.pending)
            assertTrue(vm.state.value.capturing)
        }
}
