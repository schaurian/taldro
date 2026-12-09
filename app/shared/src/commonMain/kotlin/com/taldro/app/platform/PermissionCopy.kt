package com.taldro.app.platform

/**
 * Why taldro asks for each permission, in one place for both phones (review #6, App Store 5.1.1).
 *
 * iOS shows these in its own permission alerts from `app/iosApp/taldro/Info.plist`; Android shows [CAMERA] on the
 * panel that asks before its system dialog. `IosPermissionStringsTest` holds the plist to these words, so a
 * change here that is not made there (or the other way round) fails a build.
 *
 * Each says what the permission is used for and nothing it is not: one camera grant takes item photos, finds an
 * item from a photo and reads codes, on both platforms; speech is recognised on the device only.
 */
object PermissionCopy {
    const val CAMERA: String =
        "taldro uses the camera to take photos of your things, to find an item from a photo and to scan QR " +
            "codes and barcodes."
    const val NFC: String = "taldro reads the NFC tag you hold the top of your iPhone to, to find or label your things."
    const val MICROPHONE: String = "taldro uses the microphone only while you ask a question by voice."
    const val SPEECH: String =
        "taldro turns your spoken question into text on this iPhone, and sends only that text with your question."
}
