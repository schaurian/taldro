package com.taldro.app.platform

import kotlinx.cinterop.BetaInteropApi
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.allocArrayOf
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.usePinned
import platform.Foundation.NSData
import platform.Foundation.NSString
import platform.Foundation.NSUTF8StringEncoding
import platform.Foundation.create
import platform.Foundation.dataUsingEncoding
import platform.posix.memcpy

/**
 * The four conversions every iOS actual needs, in one place rather than once per file. `usePinned`
 * throws on an empty array, so both directions special-case zero length: a zero-byte photo and a
 * zero-byte Keychain value are both real inputs a caller can produce.
 */
@OptIn(ExperimentalForeignApi::class)
fun NSData.toByteArray(): ByteArray {
    val size = length.toInt()
    if (size == 0) return ByteArray(0)
    return ByteArray(size).apply {
        usePinned { pinned -> memcpy(pinned.addressOf(0), bytes, length) }
    }
}

@OptIn(ExperimentalForeignApi::class, BetaInteropApi::class)
fun ByteArray.toNSData(): NSData =
    if (isEmpty()) {
        NSData()
    } else {
        memScoped { NSData.create(bytes = allocArrayOf(this@toNSData), length = size.toULong()) }
    }

@OptIn(BetaInteropApi::class)
fun String.toNSData(): NSData = (this as NSString).dataUsingEncoding(NSUTF8StringEncoding) ?: NSData()

@OptIn(BetaInteropApi::class)
fun NSData.decodeUtf8(): String? = NSString.create(data = this, encoding = NSUTF8StringEncoding) as String?
