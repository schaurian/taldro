package com.taldro.app.platform

/**
 * How Home lists the inventory (redesign spec 3.1). The three choices persist per device, so the screen a
 * person set up is the screen they get back; the first launch ever is [HomeScope.EVERYTHING], because that is
 * the view the app could not express at any tap count before.
 *
 * `wire` is what reaches the store. A value written by a future version degrades to the default rather than
 * throwing, exactly as [ThemeChoice.fromWire] and `Role.fromWire` do.
 */
enum class HomeScope(
    val wire: String,
) {
    EVERYTHING("everything"),
    LEVEL("level"),
    ;

    /** The web's own wording (web design 4.2), which this control copies exactly. */
    val label: String get() = if (this == EVERYTHING) "Everything" else "This level"

    companion object {
        fun fromWire(wire: String?): HomeScope = entries.firstOrNull { it.wire == wire } ?: EVERYTHING
    }
}

/**
 * The five sorts Home offers (#167, parity row H8a). [ADDED] is the server's own `order by id` over UUIDv7 and
 * therefore the only order that does not rewrite itself as pages land; the other four are client-side over what
 * is loaded, and the screen says so whenever more pages exist.
 *
 * The order of the entries is the order they are offered in, and it is the web's `SORTS`
 * (`ui/web/src/routes/items/ListPage.tsx`): the three shared ones first, then Number and Quantity. The labels
 * are the web's `SORT_LABEL`, which is itself a copy of the three that were here first.
 *
 * There is no `next()` any more. Five values are past what a cycling chip can carry -- four taps to reach the
 * last one, and no way to see what the choices are without making them -- so the chip opens a menu.
 */
enum class HomeSort(
    val wire: String,
    val label: String,
) {
    ADDED("added", "As added"),
    NAME("name", "Name A–Z"),
    CHANGED("changed", "Recently changed"),
    NUMBER("number", "Number"),
    QUANTITY("quantity", "Quantity"),
    ;

    companion object {
        fun fromWire(wire: String?): HomeSort = entries.firstOrNull { it.wire == wire } ?: ADDED
    }
}

/** Rows carry a locate line, cards carry a bigger photograph. Home defaults to rows: it is a mixed-location list. */
enum class HomeLayout(
    val wire: String,
) {
    ROWS("rows"),
    CARDS("cards"),
    ;

    fun toggled(): HomeLayout = if (this == ROWS) CARDS else ROWS

    /** The label names what the control switches TO, so the word and the action agree. */
    val label: String get() = if (this == ROWS) "Cards" else "Rows"

    companion object {
        fun fromWire(wire: String?): HomeLayout = entries.firstOrNull { it.wire == wire } ?: ROWS
    }
}

data class HomeView(
    val scope: HomeScope = HomeScope.EVERYTHING,
    val sort: HomeSort = HomeSort.ADDED,
    val layout: HomeLayout = HomeLayout.ROWS,
)

/**
 * The persisted [HomeView], beside [ThemePreference] and shaped like it: one synchronous read at construction,
 * one synchronous write per tap, and a store of its own that no sign-out wipe reaches. How a person likes to
 * look at their things is not a credential and has nothing to do with the session record spec 6.2 pins.
 */
interface HomePreference {
    fun read(): HomeView

    fun write(view: HomeView)

    /** What `AppGraph` builds unless the app shell passes one: nothing reaches disk, which is what a test wants. */
    class InMemory(
        private var stored: HomeView = HomeView(),
    ) : HomePreference {
        override fun read(): HomeView = stored

        override fun write(view: HomeView) {
            stored = view
        }
    }

    companion object {
        const val KEY_SCOPE = "home_scope"
        const val KEY_SORT = "home_sort"
        const val KEY_LAYOUT = "home_layout"
    }
}

expect fun homePreference(): HomePreference
