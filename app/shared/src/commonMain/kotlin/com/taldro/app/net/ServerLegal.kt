package com.taldro.app.net

import com.taldro.app.ai.AiCopy
import com.taldro.app.api.generated.models.LegalInfo
import com.taldro.app.ui.components.Legal

/**
 * `GET /server`'s `legal`: where THIS server's privacy policy, its AI section and its help address live, as its
 * operator configured them (`TALDRO_PRIVACY_URL`, `TALDRO_AI_PRIVACY_URL`, `TALDRO_SUPPORT_EMAIL`). A null link is
 * drawn as no link: taldro.com's policy does not speak for somebody else's server. A null support address mails
 * the taldro project, which is who can fix the software.
 */
data class ServerLegal(
    val privacyUrl: String?,
    val aiPrivacyUrl: String?,
    val supportEmail: String?,
) {
    companion object {
        /**
         * What the app holds until a server has said, and for a server older than the field: the published
         * app's own policy, which the stores require to be reachable from the sign-in screen before any server
         * has answered. The hosted instance's chart configures these same values.
         */
        val HOSTED: ServerLegal = ServerLegal(Legal.PRIVACY_URL, AiCopy.DISCLOSURE_URL, null)
    }
}

/** Absent is an older server ([ServerLegal.HOSTED]); present is the operator's word, nulls included. */
fun LegalInfo?.toServerLegal(): ServerLegal =
    if (this == null) ServerLegal.HOSTED else ServerLegal(privacyUrl, aiPrivacyUrl, supportEmail)
