package com.taldro.app.ui.text

// The item number, as the API renders it and as the app has to read it back (API spec section 9).
//
// An item holds at most one number, and a number lives in the same per-inventory namespace as the tags: a
// string is held once, whichever kind holds it. That is why a refused number and a refused tag arrive as the
// same 409 `tag_taken`, and why the only thing that says which control the API was answering is the control
// that was open when it came back.
//
// Pure functions, in `commonMain` and outside Compose, so the unit tests pin the rendering and the shape test
// rather than a screenshot doing it. The web half's `ui/web/src/lib/itemNumber.ts` is the same three values.

/** The longest custom number the API accepts: trimmed, 1 to 64 characters. */
const val NUMBER_MAX_LENGTH: Int = 64

/** One past the last number the counter can hand out. `next_number` may be set to it. */
const val COUNTER_EXHAUSTED: Int = 1_000_000

/** The numeral sign the badge and the field carry, so the glyph is written once. */
const val NUMBER_SIGN: String = "№"

/**
 * Exactly the counter's own rendering: three digits, a hyphen, three digits. It is NOT what makes a string a
 * valid number — any text up to [NUMBER_MAX_LENGTH] is one — so nothing that writes uses this. It decides two
 * offers: Home's "Look the number up" on a search that found nothing, and whether a miss is worth one extra
 * scoped lookup to find out if this inventory retired it.
 */
private val COUNTER_SHAPE = Regex("^\\d{3}-\\d{3}$")

fun numberShaped(text: String): Boolean = COUNTER_SHAPE.matches(text)

/**
 * The counter's rendering of its integer, `{:03}-{:03}` of `n / 1000` and `n % 1000`: 0 is `000-000` and
 * 999 999 is `999-999`.
 *
 * Null at [COUNTER_EXHAUSTED] and above, which is not a number but the counter's end — rendering it as
 * `1000-000` would name a number no inventory can hold, and the settings block says so in words instead.
 * Negative is null for the same reason: there is no number below `000-000`.
 */
fun counterNumber(n: Int): String? {
    if (n < 0 || n >= COUNTER_EXHAUSTED) return null
    return pad(n / 1000) + "-" + pad(n % 1000)
}

private fun pad(part: Int): String = part.toString().padStart(3, '0')

/** "№ 000-042" — the one place the badge's text is built, so the badge and the row cannot drift. */
fun numberLabel(number: String): String = "$NUMBER_SIGN $number"

// --- the words the API's three number answers get, in one place, because two layers say them -------------
// The view model puts them on a field node and the sheet puts them in its banner; a copy that lived in only
// one of the two would leave the other quoting the server's raw message at the reader.

/** A 409 `tag_taken` answering a NUMBER: the string is on another item, as that item's tag or as its number. */
fun numberTakenMessage(tag: String): String = "${tag.ifBlank { "That number" }} already belongs to another item"

/** A 409 `number_retired`, in the web half's words plus where the rule that caused it lives. */
fun numberRetiredMessage(tag: String): String =
    "${tag.ifBlank { "That number" }} belonged to an item that was deleted; " +
        "an owner can change that in the inventory's settings"

/**
 * A 409 `numbers_exhausted`: the counter has walked the whole range. Both ways out are named, because neither
 * is obvious and one of them is a setting on another screen.
 */
const val NUMBERS_EXHAUSTED_MESSAGE: String =
    "Every number up to 999-999 is used — give this item a number, " +
        "or an owner can switch numbering off in the inventory's settings"

// --- the order a run of numbers is in (#167, parity row H8a) ----------------------------------------------

/**
 * Item numbers in NUMERIC order, which is the order a printed run of labels is in: `000-009` before `000-010`,
 * and `9` before `10`.
 *
 * Digits are compared as digits and not as text. The counter's own numbers are zero-padded to three, so text
 * order happens to agree with number order for those -- and that is exactly what makes the string comparison
 * the web uses (`ui/web/src/routes/items/ListPage.tsx`, `sorted`, `case 'number'`) look right until
 * somebody types a custom number. A custom number is any text up to [NUMBER_MAX_LENGTH]: "9" and "10" are both legal,
 * and as text "10" sorts first, which is the one thing a person matching a shelf against a printed run would
 * notice immediately.
 *
 * So: each run of digits is compared by value (leading zeros stripped, then by length and then lexically, so
 * a number longer than `Int` cannot overflow anything), and everything between the runs is compared as text,
 * case-insensitively. `shelf-2` before `shelf-10`, `000-004` before `000-042`.
 */
fun compareNumbers(
    a: String,
    b: String,
): Int {
    var i = 0
    var j = 0
    while (i < a.length && j < b.length) {
        if (a[i].isDigit() && b[j].isDigit()) {
            val startA = i
            val startB = j
            while (i < a.length && a[i].isDigit()) i++
            while (j < b.length && b[j].isDigit()) j++
            val digitsA = a.substring(startA, i).trimStart('0')
            val digitsB = b.substring(startB, j).trimStart('0')
            if (digitsA.length != digitsB.length) return digitsA.length - digitsB.length
            val byValue = digitsA.compareTo(digitsB)
            if (byValue != 0) return byValue
        } else {
            val byChar = a[i].lowercaseChar().compareTo(b[j].lowercaseChar())
            if (byChar != 0) return byChar
            i++
            j++
        }
    }
    // Whatever is left over decides: the shorter string is the smaller one. Two spellings of the same
    // number ("000-004" and "000-0004") run out together and compare equal, which they are.
    return (a.length - i) - (b.length - j)
}
