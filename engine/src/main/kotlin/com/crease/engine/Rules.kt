package com.crease.engine

import kotlinx.serialization.Serializable
import kotlin.math.roundToInt

const val BALLS_PER_OVER = 6
const val PENALTY_RUNS = 5

/** Offences for the same time-wasting rule before penalty runs apply (two warnings, then a penalty). */
private const val TIME_WARNINGS = 2

@Serializable
enum class Format(val label: String) { T20("T20"), ODI("ODI"), TEST("Test") }

/** A block of overs with its limit on fielders outside the 30-yard circle. Bounds are in legal balls. */
data class Powerplay(val label: String, val fromBall: Int, val untilBall: Int, val maxOutside: Int)

/** Everything that varies by format. The engine never branches on [Format] outside this class. */
@Serializable
data class Rules(
    val format: Format,
    val oversPerInnings: Int?,
    val inningsPerSide: Int,
    val freeHit: Boolean,
    val superOverOnTie: Boolean,
    val days: Int = 1,
    val oversPerDay: Int = 90,
) {
    val isLimitedOvers get() = oversPerInnings != null
    val totalInnings get() = inningsPerSide * 2

    /** Law 14.1: the lead needed depends on the scheduled length of the match. */
    val followOnLead get() = when {
        days >= 5 -> 200
        days >= 3 -> 150
        days == 2 -> 100
        else -> 75
    }

    /** Overs after which the fielding side may take a new ball. Null when the format has no such rule. */
    val newBallAfterOvers get() = if (isLimitedOvers) null else 80

    /** Fielding time-wasting warnings restart after this many overs in a Test innings. */
    val warningResetOvers get() = if (isLimitedOvers) null else 80

    /** ODIs start with two balls. From over 35 one of them is used at both ends, unless the innings is 25 overs or fewer. */
    fun singleBallFromOver(inningsOvers: Int?) = if (format == Format.ODI && (inningsOvers ?: 0) > 25) 34 else null

    fun powerplays(inningsOvers: Int?): List<Powerplay> {
        val overs = inningsOvers ?: return emptyList()
        val balls = overs * BALLS_PER_OVER
        return when (format) {
            Format.T20 -> {
                val end = (balls * 0.3).roundToInt()
                listOf(Powerplay("Powerplay", 0, end, 2), Powerplay("Middle and death", end, balls, 5))
            }
            Format.ODI -> {
                val block = (overs / 5.0).roundToInt() * BALLS_PER_OVER
                listOf(
                    Powerplay("Powerplay 1", 0, block, 2),
                    Powerplay("Powerplay 2", block, balls - block, 4),
                    Powerplay("Powerplay 3", balls - block, balls, 5),
                )
            }
            Format.TEST -> emptyList()
        }
    }

    companion object {
        fun of(format: Format, superOverOnTie: Boolean = format == Format.T20, testDays: Int = 5) = when (format) {
            Format.T20 -> Rules(format, 20, 1, freeHit = true, superOverOnTie)
            Format.ODI -> Rules(format, 50, 1, freeHit = true, superOverOnTie)
            Format.TEST -> Rules(format, null, 2, freeHit = false, superOverOnTie = false, days = testDays)
        }
    }
}

/** Law 18 onwards. [creditsBowler] decides the bowling figures. */
@Serializable
enum class Dismissal(val label: String, val creditsBowler: Boolean) {
    BOWLED("Bowled", true),
    CAUGHT("Caught", true),
    LBW("LBW", true),
    STUMPED("Stumped", true),
    HIT_WICKET("Hit wicket", true),
    RUN_OUT("Run out", false),
    OBSTRUCTING("Obstructing the field", false),
    HIT_TWICE("Hit the ball twice", false),
    TIMED_OUT("Timed out", false),
    RETIRED_OUT("Retired out", false);

    /** Dismissals in which completed runs still count. */
    val allowsRuns get() = this == RUN_OUT || this == OBSTRUCTING

    /** Dismissals in which either batter can be the one out. */
    val eitherBatter get() = this == RUN_OUT || this == OBSTRUCTING

    val needsFielder get() = this == CAUGHT || this == STUMPED || this == RUN_OUT

    companion object {
        private val offNoBall = setOf(RUN_OUT, OBSTRUCTING, HIT_TWICE)
        private val offWide = setOf(RUN_OUT, OBSTRUCTING, STUMPED, HIT_WICKET)
        private val offLegalBall = entries.toSet() - TIMED_OUT - RETIRED_OUT

        /** A free hit keeps its no-ball protection even when the ball itself is called wide. */
        fun allowed(extra: Extra, freeHit: Boolean): Set<Dismissal> {
            val byBall = when (extra) {
                Extra.WIDE -> offWide
                Extra.NO_BALL, Extra.NO_BALL_BYE, Extra.NO_BALL_LEG_BYE -> offNoBall
                Extra.BYE, Extra.LEG_BYE -> setOf(RUN_OUT, OBSTRUCTING)
                Extra.NONE -> offLegalBall
            }
            return if (freeHit) byBall intersect offNoBall else byBall
        }
    }
}

/** How the runs on a delivery are credited. */
@Serializable
enum class Extra(val isLegal: Boolean) {
    NONE(true), BYE(true), LEG_BYE(true),
    WIDE(false), NO_BALL(false), NO_BALL_BYE(false), NO_BALL_LEG_BYE(false);

    val isNoBall get() = this == NO_BALL || this == NO_BALL_BYE || this == NO_BALL_LEG_BYE

    /** The one-run penalty added for an illegal delivery. */
    val automaticRuns get() = if (isLegal) 0 else 1
}

/**
 * Law 17 and the playing conditions: a fifth of the innings each. When the overs do not divide by five,
 * the remainder is how many bowlers may bowl one extra.
 */
fun bowlerMayStartOver(oversPerInnings: Int?, oversAlready: Int, others: Collection<Int>): Boolean {
    val total = oversPerInnings ?: return true
    val base = total / 5
    if (oversAlready < base) return true
    return oversAlready == base && others.count { it > base } < total % 5
}

internal fun isPenaltyOffence(offences: Int) = offences > TIME_WARNINGS
