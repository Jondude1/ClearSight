package com.jondude.clearsight

import com.jondude.clearsight.brain.Brain
import com.jondude.clearsight.brain.CalEvent
import com.jondude.clearsight.brain.Item
import com.jondude.clearsight.brain.ItemState
import com.jondude.clearsight.brain.Mode
import com.jondude.clearsight.brain.ModeEngine
import com.jondude.clearsight.brain.Outcome
import com.jondude.clearsight.brain.Rule
import com.jondude.clearsight.brain.RuleKind
import com.jondude.clearsight.brain.Scorer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneId
import java.time.ZonedDateTime

class BrainTest {
    private val now = 1_800_000_000_000L
    private var n = 0

    private fun item(
        pkg: String = "com.discord", app: String = "Discord", sender: String = "printers",
        text: String = "new layer shift photos", category: String? = null, time: Long = now,
    ) = Item(
        id = "i${n++}", key = "k$pkg$sender", pkg = pkg, appLabel = app, sender = sender,
        title = sender, text = text, time = time, category = category,
    )

    @Test fun featuresIncludeAppSenderAndWords() {
        val f = Scorer.features(item(text = "The Kobra print finished early"), Mode.DESK)
        assertTrue("app:com.discord" in f)
        assertTrue("sender:com.discord|printers" in f)
        assertTrue("word:kobra" in f)
        assertFalse("word:the" in f)
    }

    @Test fun callsBeatPromotionsBeforeAnyLearning() {
        val b = Brain()
        val call = Scorer.probability(b, item(pkg = "com.phone", category = "call"), Mode.DESK)
        val promo = Scorer.probability(b, item(pkg = "com.shop", category = "promo"), Mode.DESK)
        assertTrue(call > 0.7)
        assertTrue(promo < 0.3)
    }

    @Test fun openingTeachesItToShow() {
        var b = Brain()
        val maria = { item(pkg = "com.microsoft.teams", app = "Teams", sender = "Maria", text = "can you join the roadmap call") }
        assertFalse(Scorer.decide(b, emptyList(), maria(), Mode.DESK, 10).show)
        repeat(6) { b = Scorer.learn(b, maria(), Mode.DESK, Outcome.OPENED) }
        val d = Scorer.decide(b, emptyList(), maria(), Mode.DESK, 10)
        assertTrue(d.show)
        assertTrue(d.reason, d.reason.contains("you open Maria (Teams) 6 of 6"))
    }

    @Test fun holdingTeachesItToWait() {
        var b = Brain()
        val li = { item(pkg = "com.linkedin", app = "LinkedIn", sender = "LinkedIn", text = "3 new job alerts", category = "social") }
        repeat(6) { b = Scorer.learn(b, li(), Mode.DESK, Outcome.HELD) }
        val d = Scorer.decide(b, emptyList(), li(), Mode.HOME, 20)
        assertFalse(d.show)
        assertTrue(d.reason, d.reason.startsWith("Held: you skip LinkedIn"))
    }

    @Test fun rulesBeatLearning() {
        var b = Brain()
        val d0 = item()
        repeat(8) { b = Scorer.learn(b, d0, Mode.DESK, Outcome.OPENED) }
        val never = Rule("r1", RuleKind.NEVER, "app:com.discord", "Discord", now)
        val d = Scorer.decide(b, listOf(never), d0, Mode.DESK, 10)
        assertFalse(d.show)
        assertTrue(d.hidden)

        val after6 = Rule("r2", RuleKind.AFTER_6PM, "app:com.discord", "Discord", now)
        assertFalse(Scorer.decide(b, listOf(after6), d0, Mode.HOME, 14).show)
        assertTrue(Scorer.decide(b, listOf(after6), d0, Mode.HOME, 19).show)
    }

    @Test fun personRuleBeatsAppRule() {
        val jenna = item(pkg = "com.google.messages", app = "Messages", sender = "Jenna", text = "running late")
        val rules = listOf(
            Rule("a", RuleKind.ALWAYS, Scorer.senderKey(jenna.pkg, "Jenna"), "Jenna", now),
            Rule("b", RuleKind.HOLD, Scorer.appKey(jenna.pkg), "Messages", now),
        )
        assertTrue(Scorer.decide(Brain(), rules, jenna, Mode.DESK, 10).show)
    }

    @Test fun drivingOnlyLetsTheAlwaysListThrough() {
        var b = Brain()
        val maria = item(pkg = "com.microsoft.teams", app = "Teams", sender = "Maria", category = "msg")
        repeat(10) { b = Scorer.learn(b, maria, Mode.DESK, Outcome.OPENED) }
        assertFalse(Scorer.decide(b, emptyList(), maria, Mode.DRIVE, 10).show)
        val always = Rule("a", RuleKind.ALWAYS, Scorer.senderKey(maria.pkg, "Maria"), "Maria", now)
        assertTrue(Scorer.decide(b, listOf(always), maria, Mode.DRIVE, 10).show)
    }

    @Test fun meetingsRaiseTheBar() {
        var b = Brain()
        val x = item(category = "email", pkg = "com.google.gm", app = "Gmail", sender = "Store")
        repeat(2) { b = Scorer.learn(b, x, Mode.HOME, Outcome.OPENED) }
        val p = Scorer.probability(b, x, Mode.DESK)
        assertTrue(p in Mode.HOME.bar..Mode.MEETING.bar)
        assertFalse(Scorer.decide(b, emptyList(), x, Mode.MEETING, 10).show)
    }

    @Test fun suggestionsNeedEnoughEvidence() {
        var b = Brain()
        val amz = item(pkg = "com.amazon", app = "Amazon", sender = "", text = "package arrives tuesday")
        repeat(4) { b = Scorer.learn(b, amz, Mode.DESK, Outcome.HELD) }
        assertTrue(Scorer.suggestions(b, emptyList(), emptySet()).isEmpty())
        repeat(4) { b = Scorer.learn(b, amz, Mode.DESK, Outcome.HELD) }
        val s = Scorer.suggestions(b, emptyList(), emptySet())
        assertEquals(1, s.size)
        assertEquals(RuleKind.HOLD, s[0].kind)
        assertEquals("Amazon can wait for a break", s[0].text)
        assertTrue(Scorer.suggestions(b, emptyList(), setOf("HOLD|app:com.amazon")).isEmpty())
    }

    @Test fun tuneMovesTheScoreRightAway() {
        val x = item()
        val before = Scorer.probability(Brain(), x, Mode.DESK)
        val after = Scorer.probability(Scorer.tune(Brain(), x, more = true), x, Mode.DESK)
        assertTrue(after - before > 0.3)
    }

    @Test fun homeListsPinnedFirstThenFreshest() {
        val a = item(time = now - 60_000).copy(shown = true, score = 0.7)
        val b = item(time = now - 4 * Scorer.HOUR).copy(shown = true, score = 0.9)
        val c = item(time = now - 120_000).copy(shown = true, score = 0.6, pinned = true)
        val gone = item(time = now).copy(shown = true, score = 0.99, state = ItemState.OPENED)
        val top = Scorer.top(listOf(a, b, c, gone), now)
        assertEquals(listOf(c.id, a.id, b.id), top.map { it.id })
    }

    @Test fun modeFollowsCalendarAndWorkHours() {
        val zone = ZoneId.of("America/New_York")
        val mon10 = ZonedDateTime.of(2026, 12, 21, 10, 0, 0, 0, zone).toInstant().toEpochMilli()
        val sat10 = ZonedDateTime.of(2026, 12, 19, 10, 0, 0, 0, zone).toInstant().toEpochMilli()
        val call = CalEvent("Roadmap call", mon10 + 3 * 60_000, mon10 + 63 * 60_000)
        assertEquals(Mode.MEETING, ModeEngine.current(mon10, zone, listOf(call), null))
        assertEquals(Mode.DESK, ModeEngine.current(mon10, zone, emptyList(), null))
        assertEquals(Mode.HOME, ModeEngine.current(sat10, zone, emptyList(), null))
        assertEquals(Mode.BENCH, ModeEngine.current(mon10, zone, listOf(call), Mode.BENCH))
        assertEquals("in 1h 42m", ModeEngine.until(0, 102 * 60_000L))
    }
}
