package app.kyn

import java.time.LocalDate
import java.time.LocalDateTime
import org.junit.Assert.assertEquals
import org.junit.Test

class PostponeTest {
    private val today = LocalDate.of(2026, 11, 18) // a Wednesday
    private fun lines(l: String, at: String) = Postpone.lines(l, LocalDateTime.parse(at), today)

    @Test fun hourKeepsDueDateAndChangesReminder() = assertEquals(
        listOf("- [ ] Arzt 📅 2026-11-18 ⏰ 2026-11-18 10:05"),
        lines("- [ ] Arzt 📅 2026-11-18 ⏰ 2026-11-18 09:00", "2026-11-18T10:05"),
    )

    @Test fun taskWithOnlyADateGetsAReminder() = assertEquals(
        listOf("  - [ ] Arzt 📅 2026-11-18 ⏰ 2026-11-18 10:00 #tag"),
        lines("  - [ ] Arzt 📅 2026-11-18 #tag", "2026-11-18T10:00"),
    )

    @Test fun earlierDueDateMovesAlongLaterOneStays() {
        assertEquals(
            listOf("- [ ] A 📅 2026-11-19 ⏳ 2026-11-19 ⏰ 2026-11-19 09:00"),
            lines("- [ ] A 📅 2026-11-18 ⏳ 2026-11-17 ⏰ 2026-11-18 09:00", "2026-11-19T09:00"),
        )
        assertEquals(
            listOf("- [ ] A 📅 2026-11-30 ⏰ 2026-11-19 09:00"),
            lines("- [ ] A 📅 2026-11-30 ⏰ 2026-11-18T9:00", "2026-11-19T09:00"),
        )
    }

    @Test fun recurringTaskMovesOnlyThisOccurrence() {
        assertEquals(
            listOf(
                "- [ ] Müll 📅 2026-11-25 ⏰ 2026-11-25 09:00 🔁 every week",
                "- [ ] Müll 📅 2026-11-19 ⏰ 2026-11-19 09:00",
            ),
            lines("- [ ] Müll 📅 2026-11-18 ⏰ 2026-11-18 09:00 🔁 every week", "2026-11-19T09:00"),
        )
        assertEquals(
            listOf("- [ ] Müll 🔁 every day 📅 2026-11-19", "- [ ] Müll 📅 2026-11-18 ⏰ 2026-11-18 10:00"),
            lines("- [ ] Müll 🔁 every day 📅 2026-11-18", "2026-11-18T10:00"),
        )
    }

    @Test fun whenDoneRuleMovesTheTaskItself() = assertEquals(
        listOf("- [ ] Gießen 📅 2026-11-19 ⏰ 2026-11-19 09:00 🔁 every 3 days when done"),
        lines("- [ ] Gießen 📅 2026-11-18 🔁 every 3 days when done", "2026-11-19T09:00"),
    )

    @Test fun postponedLineIsReadByReminders() {
        val l = lines("- [ ] Arzt 📅 2026-11-18", "2026-11-19T07:30").single()
        val at = Reminders.parse("a.md", l, "09:00")!!.at
        assertEquals(LocalDateTime.parse("2026-11-19T07:30").atZone(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli(), at)
    }

    @Test fun hoursCrossMidnight() =
        assertEquals(LocalDateTime.parse("2026-11-19T00:30"), Postpone.inHours(1, LocalDateTime.parse("2026-11-18T23:30:45")))

    @Test fun repeatRuleIsSetReplacedAndRemoved() {
        val l = "- [ ] Müll 📅 2026-11-18 ⏰ 2026-11-18 09:00"
        assertEquals("$l 🔁 every week", Postpone.withRule(l, "every week"))
        assertEquals("$l 🔁 every day", Postpone.withRule("$l 🔁 every week", "every day"))
        assertEquals(l, Postpone.withRule("$l 🔁 every week", null))
    }
}
