package com.taldro.app.platform

/**
 * What the user picked under Settings › Appearance. [SYSTEM] is the default and is what the app did before the
 * choice existed: `TaldroTheme`'s `darkTheme` defaults to `isSystemInDarkTheme()`, so System is not a fourth
 * behaviour but the one already in place, named.
 *
 * `wire` is what reaches the store, so a value written by a future version degrades to [SYSTEM] rather than
 * throwing — the same rule `Role.fromWire` follows.
 */
enum class ThemeChoice(
    val wire: String,
) {
    SYSTEM("system"),
    LIGHT("light"),
    DARK("dark"),
    ;

    /** The label the Settings row renders; copy only, never a selector (flows assert on ids). */
    val label: String get() = wire.replaceFirstChar { it.uppercase() }

    companion object {
        fun fromWire(wire: String?): ThemeChoice = entries.firstOrNull { it.wire == wire } ?: SYSTEM
    }
}

/**
 * The persisted theme choice, beside [LastBaseUrl] and shaped like it: one synchronous read at construction, one
 * synchronous write per tap, and a store of its own that no sign-out wipe reaches. A theme is not a credential and
 * has nothing to do with the session record spec 6.2 pins, so it does not live in it.
 */
interface ThemePreference {
    fun read(): ThemeChoice

    fun write(choice: ThemeChoice)

    /** What `AppGraph` builds unless the app shell passes one: nothing reaches disk, which is what a test wants. */
    class InMemory(
        private var stored: ThemeChoice = ThemeChoice.SYSTEM,
    ) : ThemePreference {
        override fun read(): ThemeChoice = stored

        override fun write(choice: ThemeChoice) {
            stored = choice
        }
    }

    companion object {
        /** The one key, shared by both actuals. */
        const val KEY = "theme_choice"
    }
}

expect fun themePreference(): ThemePreference
