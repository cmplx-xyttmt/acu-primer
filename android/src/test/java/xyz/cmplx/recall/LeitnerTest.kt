package xyz.cmplx.recall

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class LeitnerTest {
    private val day = LocalDate.parse("2026-11-17")
    private fun d(s: String) = LocalDate.parse(s)
    private fun state(box: Int, due: String = "2026-11-17") = CardState(box, d(due))

    @Test fun intervals() {
        assertEquals(listOf(1, 2, 4, 8, 16), (1..5).map { Leitner.interval(it) })
    }

    @Test fun againAndWrongGoToBoxOneTomorrow() {
        for (g in listOf(Grade.AGAIN, Grade.WRONG)) {
            assertEquals(CardState(1, d("2026-11-18")), Leitner.apply(state(4), g, day))
        }
    }

    @Test fun laterKeepsTheBoxAndComesBackTomorrow() {
        assertEquals(CardState(3, d("2026-11-18")), Leitner.apply(state(3), Grade.LATER, day))
    }

    @Test fun hardStaysInItsBox() {
        assertEquals(CardState(3, d("2026-11-21")), Leitner.apply(state(3), Grade.HARD, day))
    }

    @Test fun goodRightSeenMoveUpOne() {
        for (g in listOf(Grade.GOOD, Grade.RIGHT, Grade.SEEN)) {
            assertEquals(CardState(2, d("2026-11-19")), Leitner.apply(state(1), g, day))
        }
    }

    @Test fun boxFiveIsTheCeiling() {
        assertEquals(CardState(5, d("2026-12-03")), Leitner.apply(state(5), Grade.GOOD, day))
    }

    @Test fun flagKeepsBoxAndDue() {
        assertEquals(CardState(3, d("2026-11-10"), flagged = true), Leitner.apply(state(3, "2026-11-10"), Grade.FLAG, day))
    }

    @Test fun practiceChangesNothingButAFlagStillFlags() {
        assertEquals(state(2, "2026-11-20"), Leitner.apply(state(2, "2026-11-20"), Grade.AGAIN, day, practice = true))
        assertTrue(Leitner.apply(state(2), Grade.FLAG, day, practice = true).flagged)
    }

    @Test fun replayAppliesPendingReviewsInTimeOrder() {
        val cards = listOf(card("a", "x", due = "2026-11-17"))
        val pending = listOf(
            review("a", Grade.GOOD, at = "2026-11-17T10:00:01.000Z"),
            review("a", Grade.AGAIN, at = "2026-11-17T10:00:00.000Z"),
        )
        // again first (box 1), then good (box 2, due +2)
        assertEquals(CardState(2, d("2026-11-19")), Leitner.replay(cards, pending).single().state)
    }

    @Test fun replayIgnoresUnknownCards() {
        val cards = listOf(card("a", "x"))
        assertEquals(cards, Leitner.replay(cards, listOf(review("gone", Grade.GOOD))))
    }
}

class QueueTest {
    private val today = LocalDate.parse("2026-11-17")

    @Test fun dueFirstSkippingFlaggedAndFuture() {
        val cards = listOf(
            card("a", "x", due = "2026-11-17"),
            card("b", "x", due = "2026-11-18"),
            card("c", "x", due = "2026-11-10", flagged = true),
        )
        assertEquals(listOf("a"), Queue.due(cards, today).map { it.id })
        assertEquals(Pick(cards[0], practice = false), Queue.next(cards, today, emptyMap()))
    }

    @Test fun oldestDueFirstWithinADeck() {
        val cards = listOf(card("a2", "a", due = "2026-11-17"), card("a1", "a", due = "2026-11-12"), card("a0", "a", due = "2026-11-17"))
        assertEquals(listOf("a1", "a0", "a2"), Queue.due(cards, today).map { it.id })
    }

    // The coordinator's cases, matching nextQueue in src/shared/recall.ts.
    private val three = listOf(card("a1", "a"), card("a2", "a"), card("b1", "b"), card("c1", "c"))

    @Test fun decksTakeTurnsStartingAfterLastDeck() {
        assertEquals(listOf("b1", "c1", "a1", "a2"), Queue.due(three, today, lastDeck = "a").map { it.id })
        assertEquals(listOf("a1", "b1", "c1", "a2"), Queue.due(three, today, lastDeck = "c").map { it.id })
        assertEquals(listOf("a1", "b1", "c1", "a2"), Queue.due(three, today, lastDeck = "zz").map { it.id })
        assertEquals(listOf("a1", "b1", "c1", "a2"), Queue.due(three, today).map { it.id })
    }

    @Test fun lastDeckBetweenDeckIds() {
        assertEquals(listOf("c1", "a1", "b1", "a2"), Queue.due(three, today, lastDeck = "bb").map { it.id })
    }

    @Test fun practiceWhenNothingIsDueLeastRecentlySeenFirst() {
        val cards = listOf(
            card("a", "x", due = "2026-11-20"),
            card("b", "x", due = "2026-11-25"),
            card("c", "x", due = "2026-11-19", flagged = true),
        )
        val seen = mapOf("a" to 2_000L, "b" to 1_000L)
        assertEquals(listOf("b", "a"), Queue.practice(cards, today, seen).map { it.id })
        assertEquals(Pick(cards[1], practice = true), Queue.next(cards, today, seen))
    }

    @Test fun neverSeenComesFirstThenEarliestDue() {
        val cards = listOf(card("a", "x", due = "2026-11-25"), card("b", "x", due = "2026-11-20"), card("c", "x", due = "2026-11-19"))
        assertEquals(listOf("c", "b", "a"), Queue.practice(cards, today, emptyMap()).map { it.id })
        assertEquals(listOf("b", "c", "a"), Queue.practice(cards, today, mapOf("a" to 5L, "c" to 3L)).map { it.id })
    }

    @Test fun practiceUsesTheLaterOfServerAndLocalSeen() {
        val cards = listOf(
            card("a", "x", due = "2026-11-20", lastSeen = 9_000L), // seen recently on the laptop
            card("b", "x", due = "2026-11-20"),
        )
        assertEquals(listOf("b", "a"), Queue.practice(cards, today, mapOf("b" to 5_000L)).map { it.id })
        assertEquals(listOf("a", "b"), Queue.practice(cards, today, mapOf("b" to 10_000L)).map { it.id })
    }

    @Test fun nothingAtAll() {
        assertNull(Queue.next(listOf(card("a", "x", flagged = true)), today, emptyMap()))
    }
}

class CheckTest {
    @Test fun numberWithTolerance() {
        val c = card("n", "x", type = "number", answer = "3.14", tolerance = 0.01)
        assertTrue(Check.number(c, "3.15"))
        assertTrue(Check.number(c, " 3,13 "))
        assertFalse(Check.number(c, "3.2"))
        assertFalse(Check.number(c, "pi"))
    }

    @Test fun exactNumber() {
        val c = card("n", "x", type = "number", answer = "16")
        assertTrue(Check.number(c, "16"))
        assertTrue(Check.number(c, "16.0"))
        assertFalse(Check.number(c, "17"))
    }

    @Test fun choice() {
        val c = card("c", "x", type = "choice").copy(options = listOf("a", "b"), correct = 1)
        assertTrue(Check.choice(c, 1))
        assertFalse(Check.choice(c, 0))
    }
}

class MarkupTest {
    @Test fun inlineCode() {
        assertEquals(
            listOf(Span("use ", false), Span("xor", true), Span(" here", false)),
            Markup.spans("use `xor` here"),
        )
    }

    @Test fun unmatchedBacktickStaysLiteral() {
        assertEquals(listOf(Span("a ` b", false)), Markup.spans("a ` b"))
    }

    @Test fun fencedBlockKeepsNewlinesAndDropsLanguage() {
        val blocks = Markup.blocks("Before\nline two\n```python\nx = 1\n  y = 2\n```\nAfter")
        assertEquals(
            listOf(
                Block.Text(listOf(Span("Before\nline two", false))),
                Block.Code("x = 1\n  y = 2"),
                Block.Text(listOf(Span("After", false))),
            ),
            blocks,
        )
    }

    @Test fun unclosedFenceStillShowsCode() {
        assertEquals(listOf(Block.Text(listOf(Span("a", false))), Block.Code("b")), Markup.blocks("a\n```\nb"))
    }
}

fun card(
    id: String,
    deck: String,
    due: String = "2026-11-17",
    flagged: Boolean = false,
    type: String = "self",
    answer: String = "",
    tolerance: Double = 0.0,
    lastSeen: Long? = null,
) = Card(
    id = id, deck = deck, type = type, prompt = "?", answer = answer, tolerance = tolerance,
    state = CardState(1, LocalDate.parse(due), flagged), lastSeen = lastSeen,
)

fun review(card: String, grade: Grade, at: String = "2026-11-17T10:00:00.000Z") =
    Review(id = "$card-$at-$grade", card = card, grade = grade, practice = false, day = LocalDate.parse("2026-11-17"), at = at)
