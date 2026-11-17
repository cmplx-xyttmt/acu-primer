package xyz.cmplx.recall

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.random.Random

// Rules for deck sessions, games and stats, in plain Kotlin like Leitner.kt, so the JUnit tests in
// src/test cover them without a phone. The screens and the ViewModel only call these.

/** One answer given in a session or a game, kept for the summary at the end. */
data class Answer(val card: Card, val grade: Grade, val practice: Boolean)

/** The counts a summary shows. `answered` counts every grade except flag (an info card's "seen" too). */
data class Tally(
    val answered: Int,
    val recalled: Int, // good or right
    val hard: Int,
    val missed: Int, // again or wrong
    val missedCards: List<Card>,
) {
    companion object {
        fun of(answers: List<Answer>): Tally {
            val graded = answers.filter { it.grade != Grade.FLAG }
            val missed = graded.filter { it.grade == Grade.AGAIN || it.grade == Grade.WRONG }
            return Tally(
                answered = graded.size,
                recalled = graded.count { it.grade == Grade.GOOD || it.grade == Grade.RIGHT },
                hard = graded.count { it.grade == Grade.HARD },
                missed = missed.size,
                missedCards = missed.map { it.card }.distinctBy { it.id },
            )
        }
    }
}

object DeckSession {
    /** Every unflagged card in the deck, weakest first: box ascending, then due ascending, then id. */
    fun order(cards: List<Card>, deck: String): List<Card> =
        cards.filter { it.deck == deck && !it.state.flagged }
            .sortedWith(compareBy<Card>({ it.state.box }, { it.state.due }, { it.id }))
}

/** The stats endpoint's numbers for one deck, or for all decks together (id and title null). */
data class DeckStats(
    val id: String?,
    val title: String?,
    val cards: Int,
    val seen: Int,
    val known: Int,
    val boxes: List<Int>, // unflagged cards per box 1..5
    val answers14: Int,
    val recalled14: Int,
    val hard14: Int,
    val lastReviewed: Long?, // epoch millis
)

data class StatsReply(val decks: List<DeckStats>, val total: DeckStats, val fetchedAt: Long)

/** The words the stats screens show. Counts always, never a percentage on its own (CONTRACT.md > Stats). */
object StatsText {
    fun known(s: DeckStats) = "Known ${s.known} of ${s.cards}"

    fun recall(s: DeckStats) =
        if (s.answers14 == 0) "Recall, last 14 days: no answers yet"
        else "Recall, last 14 days: ${s.recalled14} of ${s.answers14}"

    fun lastReviewed(millis: Long?, today: LocalDate, zone: ZoneId): String {
        if (millis == null) return "Not reviewed yet"
        val at = Instant.ofEpochMilli(millis).atZone(zone)
        val day = at.toLocalDate()
        return when (day) {
            today -> "Last reviewed today, " + at.format(TIME)
            today.minusDays(1) -> "Last reviewed yesterday, " + at.format(TIME)
            else -> "Last reviewed " + at.format(if (day.year == today.year) DAY else DAY_YEAR)
        }
    }

    private val TIME = DateTimeFormatter.ofPattern("HH:mm", Locale.ENGLISH)
    private val DAY = DateTimeFormatter.ofPattern("MMM d", Locale.ENGLISH)
    private val DAY_YEAR = DateTimeFormatter.ofPattern("MMM d yyyy", Locale.ENGLISH)
}

enum class GameKind(val title: String) { HAND("Hand"), PATIENCE("Patience"), SPRINT("Sprint") }

/**
 * The cards a game starts with. `extra` counts the cards that came from a fallback rather than the
 * game's own pool (practice cards in Hand, well-answered cards in Patience and Sprint), so the
 * screen can say so in one line.
 */
data class Deal(val cards: List<Card>, val extra: Int)

/** One played trick in Hand: did you get it, and did the bot. */
data class Trick(val card: Card, val grade: Grade, val you: Boolean, val bot: Boolean)

object Games {
    const val HAND_SIZE = 5
    const val PATIENCE_SIZE = 10
    /** More than anyone answers in 60 seconds, so the sprint rarely runs out of cards. */
    const val SPRINT_SIZE = 40
    const val SPRINT_SECONDS = 60
    /** The bot's accuracy when there are no answers to base it on. */
    const val DEFAULT_BOT = 0.7

    private val graded = setOf(Grade.AGAIN, Grade.HARD, Grade.GOOD, Grade.RIGHT, Grade.WRONG)
    private val autoTypes = setOf("choice", "number")

    fun isDue(card: Card, today: LocalDate) = !card.state.flagged && card.state.due <= today

    /**
     * The research page's rule: a game answer counts for real only when the card is due; otherwise it's
     * practice and the schedule doesn't move. Patience is always practice.
     */
    fun practice(kind: GameKind, card: Card, today: LocalDate): Boolean =
        kind == GameKind.PATIENCE || !isDue(card, today)

    /** Right in a game: good or right. Hard and seen don't win a trick. */
    fun won(grade: Grade) = grade == Grade.GOOD || grade == Grade.RIGHT

    /**
     * Hand: five due cards in the Review queue's order (info cards left out: they have no right answer).
     * When fewer than five are due, the rest are practice cards, least recently seen first.
     */
    fun hand(cards: List<Card>, today: LocalDate, localSeen: Map<String, Long>): Deal {
        val playable = cards.filter { it.type != "info" }
        val due = Queue.due(playable, today).take(HAND_SIZE)
        val fill = Queue.practice(playable, today, localSeen).take(HAND_SIZE - due.size)
        return Deal(due + fill, fill.size)
    }

    /**
     * Patience: ten cards from boxes 4 and 5, least recently seen first. If there aren't ten yet, the
     * rest come from bestRecent.
     */
    fun patience(cards: List<Card>, history: List<Review>, localSeen: Map<String, Long>, today: LocalDate): Deal {
        val unflagged = cards.filter { !it.state.flagged }
        return fill(unflagged, unflagged.filter { it.state.box >= 4 }, PATIENCE_SIZE, history, localSeen, today)
    }

    /**
     * Sprint: auto-graded cards (choice and number) from box 3 and up. Self cards are left out, as the
     * research page says (too easy to tap "good" in a rush). Fallback as in Patience.
     */
    fun sprint(cards: List<Card>, history: List<Review>, localSeen: Map<String, Long>, today: LocalDate): Deal {
        val auto = cards.filter { !it.state.flagged && it.type in autoTypes }
        return fill(auto, auto.filter { it.state.box >= 3 }, SPRINT_SIZE, history, localSeen, today)
    }

    private fun fill(
        candidates: List<Card>, pool: List<Card>, size: Int,
        history: List<Review>, localSeen: Map<String, Long>, today: LocalDate,
    ): Deal {
        val main = pool.sortedWith(compareBy<Card>({ Queue.seenAt(it, localSeen) }, { it.id })).take(size)
        if (main.size == size) return Deal(main, 0)
        val ids = main.map { it.id }.toSet()
        val extra = bestRecent(candidates.filter { it.id !in ids }, history, localSeen, today).take(size - main.size)
        return Deal(main + extra, extra.size)
    }

    /**
     * "The cards with the best recent answers". The server doesn't send per-card answer history, so
     * this uses two things the phone has: its own reviews from the last 14 days (`history`), and the
     * box, since a card in box 2 or higher was last moved up by a good or right answer.
     * A card qualifies if at least half its recent answers here were good/right, or, with no recent
     * answers here, if it's in box 2 or higher. Best first: share right, then box, then most recently seen.
     */
    fun bestRecent(cards: List<Card>, history: List<Review>, localSeen: Map<String, Long>, today: LocalDate): List<Card> {
        val since = today.minusDays(13)
        val recent = history.filter { it.grade in graded && it.day >= since }.groupBy { it.card }
        fun share(c: Card): Double? = recent[c.id]?.let { rs -> rs.count { won(it.grade) }.toDouble() / rs.size }
        return cards
            .filter { c -> share(c)?.let { it >= 0.5 } ?: (c.state.box >= 2) }
            .sortedWith(
                compareByDescending<Card> { share(it) ?: -1.0 }
                    .thenByDescending { it.state.box }
                    .thenByDescending { Queue.seenAt(it, localSeen) }
                    .thenBy { it.id },
            )
    }

    /**
     * The bot's chance of getting a card from `deck` right: your recall over the last 14 days on that
     * deck. From the stats endpoint when it has answers, else from this phone's own reviews, else 0.7.
     */
    fun botAccuracy(deck: String, stats: StatsReply?, cards: List<Card>, history: List<Review>, today: LocalDate): Double {
        stats?.decks?.firstOrNull { it.id == deck }?.takeIf { it.answers14 > 0 }?.let {
            return it.recalled14.toDouble() / it.answers14
        }
        val inDeck = cards.filter { it.deck == deck }.map { it.id }.toSet()
        val since = today.minusDays(13)
        val mine = history.filter { it.card in inDeck && it.grade in graded && it.day >= since }
        if (mine.isNotEmpty()) return mine.count { won(it.grade) }.toDouble() / mine.size
        return DEFAULT_BOT
    }

    /** The bot answers one card: right with probability `accuracy`. The Random is passed in so tests can fix it. */
    fun botAnswers(accuracy: Double, random: Random): Boolean = random.nextDouble() < accuracy

    data class HandScore(val you: Int, val bot: Int)

    fun score(tricks: List<Trick>) = HandScore(tricks.count { it.you }, tricks.count { it.bot })

    /** The words under a finished hand. A close loss is reported like any other loss. */
    fun handResult(s: HandScore, played: Int): String = when {
        s.you > s.bot -> "You won ${s.you} of $played tricks, the bot won ${s.bot}. You win this hand."
        s.you < s.bot -> "You won ${s.you} of $played tricks, the bot won ${s.bot}. The bot wins this hand."
        else -> "You and the bot each won ${s.you} of $played tricks. A tie."
    }

    /** Sprint's count: right answers before the time ran out. */
    fun sprintRight(answers: List<Answer>) = answers.count { won(it.grade) }

    fun isNewBest(previous: Int?, right: Int) = right > 0 && (previous == null || right > previous)

    /** The one plain line shown when a game had to use fallback cards. Null when it didn't. */
    fun fallbackNote(kind: GameKind, deal: Deal): String? {
        if (deal.extra == 0) return null
        val main = deal.cards.size - deal.extra
        return when (kind) {
            GameKind.HAND -> "Only $main cards are due, so ${deal.extra} of these are practice and won't change the schedule."
            GameKind.PATIENCE -> "Only $main cards are in boxes 4 and 5 so far, so this round adds ${deal.extra} cards you answered well recently."
            GameKind.SPRINT -> "Only $main choice and number cards are in box 3 or higher so far, so this round adds ${deal.extra} you answered well recently."
        }
    }
}

/** This phone's own reviews, kept for 14 days for the games (the server's outbox copy is deleted once sent). */
object History {
    const val DAYS = 14L

    fun trim(history: List<Review>, today: LocalDate): List<Review> {
        val since = today.minusDays(DAYS - 1)
        return history.filter { it.day >= since }
    }
}
