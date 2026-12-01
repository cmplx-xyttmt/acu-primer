package xyz.cmplx.recall

import java.time.LocalDate

// Plain Kotlin only in this file: no Android imports, so the JUnit tests in src/test run on the
// laptop's JVM in a second, with no phone or emulator. The rules follow forgetting/CONTRACT.md.

/** Where a card sits in the Leitner boxes. `due` is a local date; the card is due when due <= today. */
data class CardState(val box: Int = 1, val due: LocalDate, val flagged: Boolean = false)

data class Deck(val id: String, val title: String, val work: Boolean = false)

data class Card(
    val id: String,
    val deck: String,
    val type: String, // "self" | "number" | "choice" | "info"
    val prompt: String,
    val answer: String = "",
    val tolerance: Double = 0.0,
    val options: List<String> = emptyList(),
    val correct: Int = -1,
    val why: String? = null,
    val source: String? = null,
    val state: CardState,
    /** When the server last saw a review of this card (epoch millis), from any device. */
    val lastSeen: Long? = null,
)

/** The grades a review can carry, with the lowercase names the API uses. */
enum class Grade(val wire: String) {
    AGAIN("again"), HARD("hard"), GOOD("good"),
    RIGHT("right"), WRONG("wrong"), SEEN("seen"), LATER("later"), FLAG("flag");

    companion object {
        fun fromWire(s: String): Grade? = entries.firstOrNull { it.wire == s }
    }
}

data class Review(
    val id: String,
    val card: String,
    val grade: Grade,
    val practice: Boolean,
    val day: LocalDate,
    val at: String, // ISO instant in UTC, e.g. 2026-11-17T18:02:11.000Z
    val device: String = "pixel",
    val note: String? = null,
)

/**
 * The daily goal (forgetting/GRILL.md, Dec 1 2026): after this many answers in a day, Review says
 * "done for today" and offers to keep going. Same number as DAILY_GOAL in src/shared/recall.ts.
 */
const val DAILY_GOAL = 20

object Leitner {
    /** Days until the next review for boxes 1..5. */
    private val intervals = listOf(1, 2, 4, 8, 16)

    fun interval(box: Int): Int = intervals[box.coerceIn(1, 5) - 1]

    /** The state after one review on `day`. Practice reviews never move box or due. */
    fun apply(state: CardState, grade: Grade, day: LocalDate, practice: Boolean = false): CardState {
        if (grade == Grade.FLAG) return state.copy(flagged = true)
        if (practice) return state
        return when (grade) {
            Grade.AGAIN, Grade.WRONG -> CardState(1, day.plusDays(1), state.flagged)
            // An info card not acted on yet (a reading not done): same box, back tomorrow.
            Grade.LATER -> state.copy(due = day.plusDays(1))
            Grade.HARD -> state.copy(due = day.plusDays(interval(state.box).toLong()))
            Grade.GOOD, Grade.RIGHT, Grade.SEEN -> {
                val box = minOf(state.box + 1, 5)
                CardState(box, day.plusDays(interval(box).toLong()), state.flagged)
            }
            Grade.FLAG -> state // handled above
        }
    }

    /**
     * Reviews that the server hasn't confirmed yet, applied on top of the states it last sent.
     * Used after a pull or a partial sync so offline answers aren't lost from the local queue.
     */
    fun replay(cards: List<Card>, pending: List<Review>): List<Card> {
        if (pending.isEmpty()) return cards
        val byId = cards.associateBy { it.id }.toMutableMap()
        for (r in pending.sortedBy { it.at }) {
            val card = byId[r.card] ?: continue
            byId[r.card] = card.copy(state = apply(card.state, r.grade, r.day, r.practice))
        }
        return cards.map { byId.getValue(it.id) }
    }
}

/** The card to show next, and whether answering it counts (due) or is practice. */
data class Pick(val card: Card, val practice: Boolean)

object Queue {
    /**
     * Due cards: unflagged, due <= today. Decks take turns: one card from each deck, then the next
     * card from each, and so on; within a deck, oldest due first. The turn order starts with the deck
     * after `lastDeck` (the deck of the card just answered, alphabetically, wrapping around), so
     * recomputing the queue after every answer doesn't keep showing the same deck.
     * Same rule as nextQueue in src/shared/recall.ts.
     */
    fun due(cards: List<Card>, today: LocalDate, lastDeck: String? = null): List<Card> {
        val byDeck = cards.filter { !it.state.flagged && it.state.due <= today }
            .sortedWith(compareBy<Card>({ it.state.due }, { it.id }))
            .groupBy { it.deck }
            .toSortedMap()
        val decks = byDeck.keys.toList()
        val start = if (lastDeck == null || decks.isEmpty()) 0 else decks.count { it <= lastDeck } % decks.size
        val lists = (decks.drop(start) + decks.take(start)).map { byDeck.getValue(it) }
        return interleave(lists)
    }

    /**
     * Practice cards: unflagged and not due, least recently seen first (never seen comes first).
     * "Seen" is the later of the server's time (any device) and this phone's own time.
     */
    fun practice(cards: List<Card>, today: LocalDate, localSeen: Map<String, Long>): List<Card> =
        cards.filter { !it.state.flagged && it.state.due > today }
            .sortedWith(compareBy<Card>({ seenAt(it, localSeen) }, { it.state.due }, { it.id }))

    fun seenAt(card: Card, localSeen: Map<String, Long>): Long =
        maxOf(card.lastSeen ?: Long.MIN_VALUE, localSeen[card.id] ?: Long.MIN_VALUE)

    fun next(cards: List<Card>, today: LocalDate, localSeen: Map<String, Long>, lastDeck: String? = null): Pick? {
        due(cards, today, lastDeck).firstOrNull()?.let { return Pick(it, practice = false) }
        return practice(cards, today, localSeen).firstOrNull()?.let { Pick(it, practice = true) }
    }

    /** Round-robin: first of each list, then second of each list, and so on. */
    private fun <T> interleave(lists: List<List<T>>): List<T> {
        val out = ArrayList<T>()
        val longest = lists.maxOfOrNull { it.size } ?: 0
        for (i in 0 until longest) for (l in lists) if (i < l.size) out += l[i]
        return out
    }
}

object Check {
    /** Parses what was typed into a number field. Accepts a comma as the decimal point. */
    fun parseNumber(typed: String): Double? = typed.trim().replace(',', '.').toDoubleOrNull()

    /** Right if |given - answer| <= tolerance. A non-numeric answer falls back to comparing text. */
    fun number(card: Card, typed: String): Boolean {
        val given = parseNumber(typed) ?: return false
        val answer = parseNumber(card.answer) ?: return typed.trim() == card.answer.trim()
        return kotlin.math.abs(given - answer) <= card.tolerance + 1e-9
    }

    fun choice(card: Card, chosen: Int): Boolean = chosen == card.correct
}
