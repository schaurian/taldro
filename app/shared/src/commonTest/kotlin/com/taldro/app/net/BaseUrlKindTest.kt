package com.taldro.app.net

import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * Which addresses may be reached without encryption. Until this existed the Android platform decided, and its
 * answer was "none" — so a self-hosted taldro on a home network could not be reached at all. The manifest now
 * permits cleartext and this is the rule instead, which means these assertions, and not a line of XML, are
 * what stands between a password and the internet.
 */
class BaseUrlKindTest {
    private fun kind(origin: String) = BaseUrl.kindOf(BaseUrl.normalize(origin).getOrThrow())

    @Test
    fun anEncryptedAddressNeedsNoJudgement() {
        assertEquals(OriginKind.Encrypted, kind("https://api.taldro.com"))
        assertEquals(OriginKind.Encrypted, kind("https://192.168.1.50:8081"))
        assertEquals(OriginKind.Encrypted, kind("https://taldro.local"))
    }

    /**
     * Every range a home, an office or an emulator actually uses, plus the four name suffixes a local network
     * is given. These are offered, with a warning; they are not silently allowed.
     */
    @Test
    fun aPlainAddressOnYourOwnNetworkIsOffered() {
        for (origin in listOf(
            "http://localhost:8081",
            "http://127.0.0.1:8081",
            "http://10.0.2.2:8090",
            "http://10.4.5.6",
            "http://192.168.1.50:8081",
            "http://172.16.0.1",
            "http://172.31.255.254",
            "http://169.254.7.7",
            "http://taldro.local:8081",
            "http://nas.lan",
            "http://taldro.home.arpa",
            "http://taldro.internal",
        )) {
            assertEquals(OriginKind.PlainOnAPrivateNetwork, kind(origin), origin)
        }
    }

    /**
     * MUST-RUN mutation: make the fallback `OriginKind.PlainOnAPrivateNetwork` (or drop the octet bounds so
     * `172.32.0.1` matches `172.16/12`) -> this fails on the first address with
     * "expected PlainOnThePublicInternet but was PlainOnAPrivateNetwork".
     *
     * A password and every photograph after it, in the clear, across the internet. There is no confirmation
     * that makes this reasonable, so there is none to give: it is refused outright. The near-misses are here
     * because an off-by-one in the private ranges is what a careless rewrite produces, and it produces exactly
     * this failure.
     */
    @Test
    fun aPlainAddressOnTheInternetIsRefused() {
        for (origin in listOf(
            "http://taldro.example.com",
            "http://api.taldro.com",
            "http://203.0.113.10",
            // Just outside 172.16/12 on either side.
            "http://172.15.0.1",
            "http://172.32.0.1",
            // Not 192.168/16.
            "http://192.169.1.1",
            // A name that merely ends in something that looks local.
            "http://notreally.localdomain",
            "http://evil.com.local.example",
        )) {
            assertEquals(OriginKind.PlainOnThePublicInternet, kind(origin), origin)
        }
    }
}
