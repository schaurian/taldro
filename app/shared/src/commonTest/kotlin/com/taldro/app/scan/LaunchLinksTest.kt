package com.taldro.app.scan

import com.taldro.app.fake.FakeClock
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** The two `https` launch links both platforms share: `/t/<tag>` and `/invite/<code>` on a taldro UI origin. */
class LaunchLinksTest {
    @Test
    fun anInviteLinkCarriesItsCode() {
        assertEquals("ABC123", LaunchLinks.inviteCode("https://ui.taldro.com/invite/ABC123"))
        assertEquals("abc", LaunchLinks.inviteCode("https://staging.ui.taldro.com/invite/abc"))
    }

    /** The UI's hosts since 2026-12-07, next to the old ones every earlier label carries: all four are taldro links. */
    @Test
    fun theCurrentAndTheLegacyHostsAreAllTaldroLinks() {
        assertEquals("box-17", LaunchLinks.tag("https://production.taldro.com/t/box-17"))
        assertEquals("box-17", LaunchLinks.tag("https://staging.taldro.com/t/box-17"))
        assertEquals("box-17", LaunchLinks.tag("https://ui.taldro.com/t/box-17"))
        assertEquals("box-17", LaunchLinks.tag("https://staging.ui.taldro.com/t/box-17"))
        assertEquals("abc", LaunchLinks.inviteCode("https://production.taldro.com/invite/abc"))
        assertEquals("abc", LaunchLinks.inviteCode("https://staging.taldro.com/invite/abc"))
        // The landing page and the API are not UI origins.
        assertNull(LaunchLinks.tag("https://taldro.com/t/box-17"))
        assertNull(LaunchLinks.tag("https://api.taldro.com/t/box-17"))
    }

    /** `useInvites.ts` builds the link with `encodeURIComponent`, so the code comes back decoded. */
    @Test
    fun anInviteCodeIsPercentDecoded() {
        assertEquals("a b/c", LaunchLinks.inviteCode("https://ui.taldro.com/invite/a%20b%2Fc"))
        assertEquals("küche", LaunchLinks.inviteCode("https://ui.taldro.com/invite/k%C3%BCche"))
    }

    @Test
    fun aTrailingSlashQueryOrFragmentIsNotPartOfTheCode() {
        assertEquals("abc", LaunchLinks.inviteCode("https://ui.taldro.com/invite/abc/"))
        assertEquals("abc", LaunchLinks.inviteCode("https://ui.taldro.com/invite/abc?utm=x"))
        assertEquals("abc", LaunchLinks.inviteCode("https://ui.taldro.com/invite/abc#top"))
    }

    @Test
    fun schemeAndHostAreCaseInsensitive() {
        assertEquals("abc", LaunchLinks.inviteCode("HTTPS://UI.Taldro.com/invite/abc"))
    }

    /** `/invites` is the signed-in list on the web, not an invite. */
    @Test
    fun anyOtherPathIsNotAnInvite() {
        assertNull(LaunchLinks.inviteCode("https://ui.taldro.com/invites"))
        assertNull(LaunchLinks.inviteCode("https://ui.taldro.com/invites/abc"))
        assertNull(LaunchLinks.inviteCode("https://ui.taldro.com/invite"))
        assertNull(LaunchLinks.inviteCode("https://ui.taldro.com/invite/"))
        assertNull(LaunchLinks.inviteCode("https://ui.taldro.com/invite/%20"))
        assertNull(LaunchLinks.inviteCode("https://ui.taldro.com/x/invite/abc"))
    }

    /**
     * An intent or `open(url:)` is a public entry point: anything that is not exactly a taldro UI origin over
     * https is nobody's link, however much of one it contains.
     */
    @Test
    fun onlyTheTaldroOriginsOverHttpsCount() {
        assertNull(LaunchLinks.inviteCode("http://ui.taldro.com/invite/abc"))
        assertNull(LaunchLinks.inviteCode("https://example.com/invite/abc"))
        assertNull(LaunchLinks.inviteCode("https://ui.taldro.com.example.com/invite/abc"))
        assertNull(LaunchLinks.inviteCode("https://ui.taldro.com@example.com/invite/abc"))
        assertNull(LaunchLinks.inviteCode("https://evil@ui.taldro.com/invite/abc"))
        assertNull(LaunchLinks.inviteCode("https://ui.taldro.com:8443/invite/abc"))
        assertNull(LaunchLinks.inviteCode("taldro-debug://invite/abc"))
    }

    @Test
    fun aMalformedEscapeIsNull() {
        assertNull(LaunchLinks.inviteCode("https://ui.taldro.com/invite/ab%G1"))
        assertNull(LaunchLinks.inviteCode("https://ui.taldro.com/invite/ab%2"))
        assertNull(LaunchLinks.inviteCode("https://ui.taldro.com/invite/ab%-1"))
    }

    @Test
    fun aTagLinkCarriesItsTag() {
        assertEquals("tt-abcdefghij234567", LaunchLinks.tag("https://ui.taldro.com/t/tt-abcdefghij234567"))
        assertEquals("box-17", LaunchLinks.tag("https://staging.ui.taldro.com/t/box-17/"))
        assertEquals("a b#c", LaunchLinks.tag("https://ui.taldro.com/t/a%20b%23c"))
        assertNull(LaunchLinks.tag("https://ui.taldro.com/t/"))
        assertNull(LaunchLinks.tag("https://example.com/t/box-17"))
    }

    /** Android's path: the tag as a QR scan, stamped by the clock it is given. */
    @Test
    fun aTagLinkIsAQrScanStampedByTheClock() {
        val clock = FakeClock()
        val scanned = LaunchLinks.scannedTag("https://ui.taldro.com/t/box-17", clock)
        assertEquals(ScannedTag("box-17", ScanSource.QR, clock.now()), scanned)
        assertNull(LaunchLinks.scannedTag("https://ui.taldro.com/invite/box-17", clock))
    }

    /** The two forms never answer for each other. */
    @Test
    fun neitherFormAnswersForTheOther() {
        assertNull(LaunchLinks.tag("https://ui.taldro.com/invite/abc"))
        assertNull(LaunchLinks.inviteCode("https://ui.taldro.com/t/abc"))
    }

    @Test
    fun anInviteIsTakenOnceAndTheNewestWins() {
        val gate = LaunchInviteGate()
        assertNull(gate.take())
        gate.offer("old")
        gate.offer("new")
        assertEquals("new", gate.pending.value)
        assertEquals("new", gate.take())
        assertNull(gate.take(), "taken once: a second screen does not get it too")
        assertNull(gate.pending.value)
    }
}
