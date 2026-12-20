package com.jondude.clearsight.brain

import kotlinx.serialization.Serializable

/** One notification from the phone, as ClearSight sees it. Plain Kotlin so the brain can be unit tested. */
@Serializable
data class Item(
    val id: String,
    /** Android's notification key; updates and removals arrive under it. */
    val key: String,
    val pkg: String,
    val appLabel: String,
    val sender: String,
    val title: String,
    val text: String,
    val time: Long,
    val category: String? = null,
    val score: Double = 0.0,
    val shown: Boolean = false,
    val pinned: Boolean = false,
    /** True when a "never" rule hides it from the glasses entirely. */
    val hidden: Boolean = false,
    val reason: String = "",
    val mode: Mode = Mode.DESK,
    val state: ItemState = ItemState.NEW,
)

enum class ItemState {
    /** Waiting on the glasses: shown items sit on the home screen, held ones in the held list. */
    NEW,
    /** Opened on the glasses or tapped on the phone. */
    OPENED,
    /** Put aside on the glasses ("hold"). */
    HELD,
    /** Swiped away on the phone. */
    DISMISSED,
    /** Popped up and nobody reacted. */
    IGNORED,
}

/** Where you are, and how high the bar is for interrupting you there. */
@Serializable
enum class Mode(val label: String, val bar: Double) {
    DESK("Desk", 0.55),
    MEETING("Meeting", 0.80),
    DRIVE("Driving", 0.92),
    BENCH("Workbench", 0.60),
    HOME("Home", 0.50),
}

@Serializable
enum class RuleKind(val verb: String) {
    ALWAYS("Always let through"),
    HOLD("Can wait for a break"),
    NEVER("Never show on the glasses"),
    AFTER_6PM("Only after 6 PM"),
    NOT_DRIVING("Never while driving"),
    PIN("Pin to home"),
}

/** Something you told ClearSight. Rules always beat what it learned. */
@Serializable
data class Rule(
    val id: String,
    val kind: RuleKind,
    /** A feature key: "app:<package>" or "sender:<package>|<name>". */
    val target: String,
    val label: String,
    val created: Long,
)

/** What ClearSight has learned about one feature (an app, a person, a word). */
@Serializable
data class Stat(
    val w: Double = 0.0,
    val seen: Int = 0,
    val opened: Int = 0,
)

@Serializable
data class Brain(
    val weights: Map<String, Stat> = emptyMap(),
    /** Human names for feature keys, e.g. "sender:com.microsoft.teams|maria" to "Maria (Teams)". */
    val labels: Map<String, String> = emptyMap(),
)

data class Decision(
    val score: Double,
    val show: Boolean,
    val reason: String,
    val pinned: Boolean = false,
    val hidden: Boolean = false,
)

/** How you reacted to an item. Each one teaches the brain something. */
enum class Outcome(val target: Double, val strength: Double) {
    OPENED(1.0, 1.0),
    HELD(0.0, 1.0),
    DISMISSED(0.0, 0.6),
    IGNORED(0.0, 0.3),
}

/** A pattern ClearSight noticed and wants you to confirm before it becomes a rule. */
data class Suggestion(
    val target: String,
    val kind: RuleKind,
    val label: String,
    val text: String,
    val evidence: String,
)
