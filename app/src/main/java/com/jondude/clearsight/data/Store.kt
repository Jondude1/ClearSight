package com.jondude.clearsight.data

import android.content.Context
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
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.security.SecureRandom
import java.time.Instant
import java.time.ZoneId
import java.util.UUID

/** Everything ClearSight keeps. It all stays on this phone. */
@Serializable
data class State(
    val items: List<Item> = emptyList(),
    val brain: Brain = Brain(),
    val rules: List<Rule> = emptyList(),
    /** Suggestions you dropped, as "KIND|target", so they aren't offered again. */
    val dismissed: Set<String> = emptySet(),
    /** A mode you picked by hand; null means Auto. */
    val manualMode: Mode? = null,
    /** When the last meeting or drive ended, so the glasses can offer what was held. */
    val breakAt: Long = 0,
    val lastMode: Mode = Mode.DESK,
    /** Tokens of glasses you approved. */
    val tokens: List<String> = emptyList(),
    /** When the glasses last asked for an update. */
    val glassesSeenAt: Long = 0,
)

/** One place that owns the state, saves it to a file and tells everyone who watches when it changes. */
object Store {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = false }
    private const val MAX_ITEMS = 400
    private const val KEEP_MS = 48 * Scorer.HOUR

    private lateinit var file: File
    private val _state = MutableStateFlow(State())
    val state: StateFlow<State> = _state

    /** Calendar events for the next day, refreshed by [com.jondude.clearsight.service.CalendarReader]. */
    val events = MutableStateFlow<List<CalEvent>>(emptyList())

    @Volatile private var ready = false
    private val lock = Any()

    fun init(ctx: Context) = synchronized(lock) {
        if (ready) return
        file = File(ctx.filesDir, "clearsight.json")
        _state.value = runCatching { json.decodeFromString(State.serializer(), file.readText()) }.getOrDefault(State())
        ready = true
    }

    private fun update(change: (State) -> State): State = synchronized(lock) {
        val next = change(_state.value)
        _state.value = next
        runCatching {
            val tmp = File(file.parentFile, "clearsight.json.tmp")
            tmp.writeText(json.encodeToString(State.serializer(), next))
            tmp.renameTo(file)
        }
        next
    }

    fun zone(): ZoneId = ZoneId.systemDefault()
    fun hour(now: Long) = Instant.ofEpochMilli(now).atZone(zone()).hour

    fun mode(now: Long = System.currentTimeMillis()): Mode =
        ModeEngine.current(now, zone(), events.value, _state.value.manualMode)

    /** Call when time passes or the calendar changes; notes the end of a meeting or a drive as a break. */
    fun tickMode(now: Long = System.currentTimeMillis()) {
        val m = mode(now)
        if (m != _state.value.lastMode) update {
            val ended = it.lastMode == Mode.MEETING || it.lastMode == Mode.DRIVE
            it.copy(lastMode = m, breakAt = if (ended) now else it.breakAt)
        }
    }

    fun setManualMode(mode: Mode?) {
        update { it.copy(manualMode = mode) }
        tickMode()
    }

    /** Cycles Auto, Desk, Workbench, Driving, Home from the glasses. */
    fun cycleMode() {
        val order = listOf(null, Mode.DESK, Mode.BENCH, Mode.DRIVE, Mode.HOME)
        val i = order.indexOf(_state.value.manualMode)
        setManualMode(order[(i + 1) % order.size])
    }

    /** A new notification: score it and keep it. Returns the item as decided. */
    fun add(raw: Item, now: Long = System.currentTimeMillis()): Item {
        val mode = mode(now)
        var result = raw
        update { s ->
            val d = Scorer.decide(s.brain, s.rules, raw, mode, hour(now))
            result = raw.copy(score = d.score, shown = d.show, pinned = d.pinned, hidden = d.hidden, reason = d.reason, mode = mode)
            // A newer post under the same key replaces the older one that was still waiting.
            val kept = s.items.filter { !(it.key == raw.key && it.state == ItemState.NEW) && now - it.time < KEEP_MS }
            s.copy(items = (kept + result).takeLast(MAX_ITEMS))
        }
        return result
    }

    fun latestFor(key: String): Item? = _state.value.items.lastOrNull { it.key == key }

    fun item(id: String): Item? = _state.value.items.firstOrNull { it.id == id }

    /** How you reacted. Learns from it and takes the item off the glasses. */
    fun react(id: String, outcome: Outcome) {
        update { s ->
            val it = s.items.firstOrNull { x -> x.id == id } ?: return@update s
            if (it.state != ItemState.NEW && outcome == Outcome.IGNORED) return@update s
            val newState = when (outcome) {
                Outcome.OPENED -> ItemState.OPENED
                Outcome.HELD -> ItemState.HELD
                Outcome.DISMISSED -> ItemState.DISMISSED
                // Ignored pop-ups stay on the home screen; only the lesson is kept.
                Outcome.IGNORED -> ItemState.NEW
            }
            s.copy(
                brain = Scorer.learn(s.brain, it, it.mode, outcome),
                items = s.items.map { x -> if (x.id == id) x.copy(state = newState) else x },
            )
        }
    }

    /** "Should have shown" or "should have held" from the Today list: a strong correction. */
    fun correct(id: String, shouldShow: Boolean) {
        update { s ->
            val it = s.items.firstOrNull { x -> x.id == id } ?: return@update s
            var b = Scorer.tune(s.brain, it, more = shouldShow)
            b = Scorer.learn(b, it, it.mode, if (shouldShow) Outcome.OPENED else Outcome.HELD)
            s.copy(brain = b, items = s.items.map { x -> if (x.id == id) x.copy(reason = if (shouldShow) "You said this should have shown" else "You said this could have waited") else x })
        }
    }

    fun tune(id: String, more: Boolean) {
        update { s ->
            val it = s.items.firstOrNull { x -> x.id == id } ?: return@update s
            s.copy(brain = Scorer.tune(s.brain, it, more))
        }
    }

    /** Adds a rule for the person if there is one, else for the app. */
    fun addRuleFor(id: String, kind: RuleKind, wholeApp: Boolean = false): Rule? {
        val it = item(id) ?: return null
        val target = if (!wholeApp && it.sender.isNotBlank() && kind in setOf(RuleKind.ALWAYS, RuleKind.PIN))
            Scorer.senderKey(it.pkg, it.sender) else Scorer.appKey(it.pkg)
        val label = Scorer.labelsFor(it)[target] ?: it.appLabel
        return addRule(kind, target, label)
    }

    fun addRule(kind: RuleKind, target: String, label: String): Rule {
        val rule = Rule(UUID.randomUUID().toString(), kind, target, label, System.currentTimeMillis())
        update { s ->
            // One rule per target and kind; a new "always" or "never" replaces the opposite.
            val opposite = mapOf(RuleKind.ALWAYS to setOf(RuleKind.NEVER, RuleKind.HOLD), RuleKind.NEVER to setOf(RuleKind.ALWAYS, RuleKind.PIN), RuleKind.HOLD to setOf(RuleKind.ALWAYS))[kind].orEmpty()
            s.copy(rules = s.rules.filterNot { r -> r.target == target && (r.kind == kind || r.kind in opposite) } + rule)
        }
        return rule
    }

    fun removeRule(id: String) = update { s -> s.copy(rules = s.rules.filterNot { it.id == id }) }

    fun dismissSuggestion(kind: RuleKind, target: String) = update { s -> s.copy(dismissed = s.dismissed + "${kind.name}|$target") }

    /** Taken off the HUD because you handled it on the phone. */
    fun clearKey(key: String, outcome: Outcome?) {
        val it = _state.value.items.lastOrNull { x -> x.key == key && x.state == ItemState.NEW } ?: return
        if (outcome != null) react(it.id, outcome)
        else update { s -> s.copy(items = s.items.map { x -> if (x.id == it.id) x.copy(state = ItemState.DISMISSED) else x }) }
    }

    fun glassesSeen(now: Long = System.currentTimeMillis()) {
        // Saving on every poll would wear the flash; only note it once a minute.
        if (now - _state.value.glassesSeenAt > 60_000) update { it.copy(glassesSeenAt = now) }
    }

    fun newToken(): String {
        val bytes = ByteArray(24).also { SecureRandom().nextBytes(it) }
        val token = bytes.joinToString("") { "%02x".format(it) }
        update { it.copy(tokens = (it.tokens + token).takeLast(4)) }
        return token
    }

    fun forgetGlasses() = update { it.copy(tokens = emptyList()) }

    fun isToken(token: String?) = token != null && token.length >= 32 && token in _state.value.tokens
}
