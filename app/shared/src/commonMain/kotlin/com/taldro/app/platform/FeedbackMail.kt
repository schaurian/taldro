package com.taldro.app.platform

import io.ktor.http.encodeURLParameter

/**
 * "Help & feedback" (Settings › About): a `mailto:` that opens the reader's own mail app with a draft they can
 * edit or discard. Nothing is sent by the app, and nothing is collected: the store listings' "no crash
 * reporting" and the privacy notice stay true, because what reaches us is only the mail the reader sends.
 */
object FeedbackMail {
    const val ADDRESS = "taldro@schauer.to"
    const val SUBJECT = "taldro feedback"
    const val LABEL = "Help & feedback"
    const val SENTENCE = "Opens your mail app. Or write to $ADDRESS."

    /**
     * The draft's address, subject and body. The body starts with two empty lines for the reader's own words and
     * ends with what a reply would ask for first. Spaces are `%20`, never `+`: RFC 6068 says so, and a mail app
     * shows a literal `+` otherwise.
     */
    fun mailto(
        version: String,
        platform: String,
        osVersion: String,
    ): String {
        val body =
            listOf("", "", "---", "Version: $version", "Platform: $platform", "OS: $osVersion").joinToString("\n")
        return "mailto:$ADDRESS?subject=${SUBJECT.encodeURLParameter()}&body=${body.encodeURLParameter()}"
    }
}

/** `"Android"` or `"iOS"`, for the feedback draft. */
expect fun platformName(): String

/** The operating system's version, `"14 (API 34)"` or `"18.2"`, for the feedback draft. */
expect fun osVersion(): String
