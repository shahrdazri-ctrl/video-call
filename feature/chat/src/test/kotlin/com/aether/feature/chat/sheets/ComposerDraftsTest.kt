package com.aether.feature.chat.sheets

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class ComposerDraftsTest {
    @Test
    fun `poll needs a question and two options, and grows a trailing empty option`() {
        var draft = PollDraft()
        assertNull(draft.toContent())
        draft = draft.copy(question = "Lunch?").withOption(0, "Pizza")
        assertNull(draft.toContent())
        draft = draft.withOption(1, "Sushi")
        assertEquals(3, draft.options.size)
        val poll = draft.toContent()!!
        assertEquals(listOf("Pizza", "Sushi"), poll.options)
        assertNull(poll.correctOptionIndex)
    }

    @Test
    fun `quiz requires a correct answer and maps it to the filled option index`() {
        var draft = PollDraft(question = "2+2?").withOption(0, "").withOption(1, "4")
        draft = draft.withOption(2, "5").toggleQuiz().copy(multipleChoice = true, explanation = "basic math")
        assertNull(draft.toContent())
        draft = draft.copy(correctIndex = 1)
        val quiz = draft.toContent()!!
        assertEquals(listOf("4", "5"), quiz.options)
        assertEquals(0, quiz.correctOptionIndex)
        assertFalse(quiz.multipleChoice)
        assertEquals("basic math", quiz.explanation)
    }

    @Test
    fun `poll options are capped`() {
        var draft = PollDraft(question = "q")
        repeat(PollDraft.MAX_OPTIONS + 3) { i -> draft = draft.withOption(draft.options.lastIndex, "o$i") }
        assertEquals(PollDraft.MAX_OPTIONS, draft.options.size)
    }

    @Test
    fun `checklist needs a title and an item`() {
        var draft = ChecklistDraft()
        assertNull(draft.toContent())
        draft = draft.copy(title = "Trip").withItem(0, " Passport ")
        assertEquals(2, draft.items.size)
        val content = draft.toContent()!!
        assertEquals("Trip", content.title)
        assertEquals(listOf("Passport"), content.items)
    }

    @Test
    fun `schedule math combines day and time and rejects the past`() {
        val now = Instant.parse("2026-05-01T10:15:30Z")
        val at = ScheduleMath.combine(LocalDate.of(2026, 5, 1), 11, 0, ZoneOffset.UTC)
        assertEquals(Instant.parse("2026-05-01T11:00:00Z"), at)
        assertTrue(ScheduleMath.isValid(at, now))
        assertFalse(ScheduleMath.isValid(now.plusSeconds(30), now))
        assertEquals(Instant.parse("2026-05-01T11:00:00Z"), ScheduleMath.suggestion(now, ZoneOffset.UTC))
        assertEquals(ScheduleMath.DAYS_AHEAD + 1, ScheduleMath.days(LocalDate.of(2026, 5, 1)).size)
    }
}
