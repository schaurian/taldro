package com.taldro.app.android

import com.taldro.app.platform.PermissionCopy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test
import java.io.File

/**
 * Review #6: the iOS permission alerts say what the permission is for, in the words Android's own panel uses.
 *
 * A JVM test over the plist rather than an iOS one, because the iOS job is not on the PR path and this rule is
 * a store requirement: an inaccurate purpose string, or one for an API the app never calls, is a rejection.
 */
class IosPermissionStringsTest {
    private val plist: String =
        listOf("../iosApp/taldro/Info.plist", "app/iosApp/taldro/Info.plist")
            .map(::File)
            .first { it.isFile }
            .readText()

    private fun value(key: String): String? =
        Regex("<key>$key</key>\\s*<string>([^<]*)</string>").find(plist)?.groupValues?.get(1)

    /**
     * Each alert's sentence is [PermissionCopy]'s, word for word.
     * Mutation: change `PermissionCopy.CAMERA` back to "…to scan the QR codes and barcodes on them." -> the
     * first assertion fails; the same for each of the four.
     */
    @Test
    fun every_alert_says_what_permission_copy_says() {
        assertEquals(PermissionCopy.CAMERA, value("NSCameraUsageDescription"))
        assertEquals(PermissionCopy.NFC, value("NFCReaderUsageDescription"))
        assertEquals(PermissionCopy.MICROPHONE, value("NSMicrophoneUsageDescription"))
        assertEquals(PermissionCopy.SPEECH, value("NSSpeechRecognitionUsageDescription"))
    }

    /**
     * Nothing in the app saves to the photo library (PHPicker needs no key), so no alert may claim it does.
     * Mutation: put `NSPhotoLibraryAddUsageDescription` back -> this fails.
     */
    @Test
    fun no_alert_for_a_permission_the_app_never_uses() {
        assertFalse(plist.contains("NSPhotoLibraryAddUsageDescription"))
        assertFalse(plist.contains("NSPhotoLibraryUsageDescription"))
    }
}
