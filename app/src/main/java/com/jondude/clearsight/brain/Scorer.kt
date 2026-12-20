package com.jondude.clearsight.brain

import kotlin.math.exp
import kotlin.math.roundToInt

/**
 * Decides what deserves the lens right now, and learns from what you open and what you put aside.
 *
 * It is a small online logistic model: every app, person and word has a weight, a reaction nudges
 * the weights toward what you did, and each mode has its own bar. Rules you set always win.
 */
object Scorer {
    private const val BIAS = -0.3
    private const val WORD_SCALE = 0.4
    private const val MAX_WORDS = 10
    private const val LEARN_RATE = 0.6
    private const val TUNE_STEP = 1.2
    private const val EVENING_HOUR = 18

    /** Android notification categories that usually matter, or usually don't. */
    private val PRIORS = mapOf(
        "call" to 1.5, "alarm" to 1.5, "msg" to 0.8, "reminder" to 0.8, "event" to 0.6,
        "email" to 0.2, "social" to -0.3, "status" to -0.4, "promo" to -0.8, "recommendation" to -0.8,
    )

    private val STOP = setOf(
        "this", "that", "with", "have", "from", "your", "you're", "will", "just", "about", "what",
        "when", "there", "their", "they", "them", "then", "than", "been", "were", "would", "could",
        "should", "here", "into", "more", "some", "only", "also", "like", "very", "over", "after",
        "before", "new", "message", "messages", "today", "tomorrow",
    )

    fun appKey(pkg: String) = "app:$pkg"
    fun senderKey(pkg: String, sender: String) = "sender:$pkg|${norm(sender)}"
    private fun modeKey(pkg: String, mode: Mode) = "appmode:$pkg@${mode.name}"

    fun norm(s: String) = s.lowercase().replace(Regex("[^\\p{L}\\p{N} ]"), "").trim().replace(Regex("\\s+"), " ")

    fun words(item: Item): List<String> =
        "${item.title} ${item.text}".lowercase()
            .split(Regex("[^\\p{L}\\p{N}]+"))
            .filter { it.length >= 4 && it !in STOP && !it.all(Char::isDigit) }
            .distinct()
            .take(MAX_WORDS)

    /** The feature keys for one item. The first two (app, sender) are the ones rules can target. */
    fun features(item: Item, mode: Mode): List<String> = buildList {
        add(appKey(item.pkg))
        if (item.sender.isNotBlank()) add(senderKey(item.pkg, item.sender))
        add(modeKey(item.pkg, mode))
        words(item).forEach { add("word:$it") }
    }

    fun labelsFor(item: Item): Map<String, String> = buildMap {
        put(appKey(item.pkg), item.appLabel)
        if (item.sender.isNotBlank()) {
            val who = item.sender.trim()
            put(senderKey(item.pkg, item.sender), if (who.equals(item.appLabel, true)) who else "$who (${item.appLabel})")
        }
    }

    private fun sigmoid(z: Double) = 1.0 / (1.0 + exp(-z))

    /** Probability you'd want to see it, before any rule. */
    fun probability(brain: Brain, item: Item, mode: Mode): Double {
        var z = BIAS + (PRIORS[item.category] ?: 0.0)
        for (f in features(item, mode)) {
            val w = brain.weights[f]?.w ?: 0.0
            z += if (f.startsWith("word:")) WORD_SCALE * w else w
        }
        return sigmoid(z)
    }

    private fun ruleFor(rules: List<Rule>, item: Item, kind: RuleKind): Rule? {
        val keys = setOf(appKey(item.pkg), if (item.sender.isNotBlank()) senderKey(item.pkg, item.sender) else "")
        // A rule on the person beats a rule on the whole app.
        return rules.filter { it.kind == kind && it.target in keys }.maxByOrNull { it.target.startsWith("sender:") }
    }

    fun decide(brain: Brain, rules: List<Rule>, item: Item, mode: Mode, hour: Int): Decision {
        val p = probability(brain, item, mode)
        val pinned = ruleFor(rules, item, RuleKind.PIN) != null
        ruleFor(rules, item, RuleKind.NEVER)?.let {
            return Decision(p, show = false, reason = "Hidden: you said never show ${it.label}", hidden = true)
        }
        ruleFor(rules, item, RuleKind.ALWAYS)?.let {
            return Decision(p, show = true, reason = "Shown: ${it.label} is on your always list", pinned = pinned)
        }
        if (mode == Mode.DRIVE) {
            ruleFor(rules, item, RuleKind.NOT_DRIVING)?.let {
                return Decision(p, show = false, reason = "Held: you said never while driving")
            }
            if (!pinned) return Decision(p, show = false, reason = "Held: only your always list gets through while driving")
        }
        ruleFor(rules, item, RuleKind.AFTER_6PM)?.let {
            if (hour < EVENING_HOUR) return Decision(p, show = false, reason = "Held until 6 PM: your rule for ${it.label}")
        }
        ruleFor(rules, item, RuleKind.HOLD)?.let {
            return Decision(p, show = false, reason = "Held: you said ${it.label} can wait")
        }
        if (pinned) return Decision(p, show = true, reason = "Shown: you pinned it", pinned = true)

        val show = p >= mode.bar
        return Decision(p, show, reasonFor(brain, item, mode, p, show))
    }

    private fun reasonFor(brain: Brain, item: Item, mode: Mode, p: Double, show: Boolean): String {
        val keyed = listOf(appKey(item.pkg)) + (if (item.sender.isNotBlank()) listOf(senderKey(item.pkg, item.sender)) else emptyList())
        val known = keyed.mapNotNull { k -> brain.weights[k]?.takeIf { it.seen >= 3 }?.let { k to it } }
        val label = { k: String -> brain.labels[k] ?: item.appLabel }
        if (show) {
            // Name the person when you open their messages; otherwise the app.
            (known.lastOrNull { it.second.w > 0 && it.first.startsWith("sender:") } ?: known.maxByOrNull { it.second.w }?.takeIf { it.second.w > 0 })
                ?.let { (k, s) -> return "Shown: you open ${label(k)} ${s.opened} of ${s.seen}" }
            return when (item.category) {
                "call" -> "Shown: a call"
                "alarm" -> "Shown: an alarm"
                "msg" -> "Shown: a message to you"
                "reminder", "event" -> "Shown: a reminder"
                else -> "Shown: looks important (${pct(p)})"
            }
        }
        if (p >= 0.5) return "Held: ${mode.label} mode raises the bar"
        known.minByOrNull { it.second.w }?.takeIf { it.second.w < 0 }?.let { (k, s) ->
            return "Held: you skip ${label(k)} ${s.seen - s.opened} of ${s.seen}"
        }
        return "Held: can probably wait (${pct(p)})"
    }

    private fun pct(p: Double) = "${(p * 100).roundToInt()}%"

    /** Nudge the weights toward what you actually did. */
    fun learn(brain: Brain, item: Item, mode: Mode, outcome: Outcome): Brain {
        val p = probability(brain, item, mode)
        val err = (outcome.target - p) * outcome.strength
        val weights = brain.weights.toMutableMap()
        for (f in features(item, mode)) {
            val s = weights[f] ?: Stat()
            val step = LEARN_RATE * err * (if (f.startsWith("word:")) WORD_SCALE else 1.0)
            weights[f] = s.copy(
                w = (s.w + step).coerceIn(-6.0, 6.0),
                seen = s.seen + 1,
                opened = s.opened + if (outcome == Outcome.OPENED) 1 else 0,
            )
        }
        return brain.copy(weights = weights, labels = brain.labels + labelsFor(item))
    }

    /** "More like this" or "less like this" from the tune menu: a strong, direct nudge on the app and person. */
    fun tune(brain: Brain, item: Item, more: Boolean): Brain {
        val weights = brain.weights.toMutableMap()
        val keys = listOf(appKey(item.pkg)) + (if (item.sender.isNotBlank()) listOf(senderKey(item.pkg, item.sender)) else emptyList())
        for (k in keys) {
            val s = weights[k] ?: Stat()
            weights[k] = s.copy(w = (s.w + if (more) TUNE_STEP else -TUNE_STEP).coerceIn(-6.0, 6.0))
        }
        return brain.copy(weights = weights, labels = brain.labels + labelsFor(item))
    }

    /** Patterns strong enough to offer as rules. Nothing becomes a rule until you keep it. */
    fun suggestions(brain: Brain, rules: List<Rule>, dismissed: Set<String>): List<Suggestion> {
        val ruled = rules.map { it.target }.toSet()
        return brain.weights
            .filter { (k, _) -> (k.startsWith("app:") || k.startsWith("sender:")) && k !in ruled }
            .mapNotNull { (k, s) ->
                if (s.seen < 5) return@mapNotNull null
                val label = brain.labels[k] ?: k.substringAfter(':')
                val rate = s.opened.toDouble() / s.seen
                when {
                    rate >= 0.8 && s.w > 0.8 && "ALWAYS|$k" !in dismissed ->
                        Suggestion(k, RuleKind.ALWAYS, label, "Always let $label through", "You opened ${s.opened} of ${s.seen}")
                    rate <= 0.15 && s.w < -0.8 && "HOLD|$k" !in dismissed ->
                        Suggestion(k, RuleKind.HOLD, label, "$label can wait for a break", "You skipped ${s.seen - s.opened} of ${s.seen}")
                    else -> null
                }
            }
            .sortedByDescending { brain.weights[it.target]?.seen ?: 0 }
    }

    /** The few things for the home screen: pinned first, then by score, fading over a few hours. */
    fun top(items: List<Item>, now: Long, n: Int = 3): List<Item> =
        items.filter { it.shown && !it.hidden && it.state == ItemState.NEW && now - it.time < 12 * HOUR }
            .sortedWith(compareByDescending<Item> { it.pinned }.thenByDescending { it.score * exp(-(now - it.time).toDouble() / (6 * HOUR)) })
            .take(n)

    fun held(items: List<Item>, now: Long, n: Int = 20): List<Item> =
        items.filter { !it.shown && !it.hidden && it.state == ItemState.NEW && now - it.time < 12 * HOUR }
            .sortedByDescending { it.time }
            .take(n)

    const val HOUR = 3_600_000L
}
