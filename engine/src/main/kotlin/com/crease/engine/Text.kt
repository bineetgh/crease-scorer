package com.crease.engine

internal fun count(n: Int, noun: String) = "$n $noun${if (n == 1) "" else "s"}"

/** Compact over-summary symbol, such as "4", "3wd", "nb1" or "W". */
internal fun ballLabel(extra: Extra, runs: Int, wicket: Boolean): String {
    val ball = when (extra) {
        Extra.NONE -> if (runs == 0) "•" else "$runs"
        Extra.BYE -> "${runs}b"
        Extra.LEG_BYE -> "${runs}lb"
        Extra.WIDE -> if (runs == 0) "wd" else "${runs + 1}wd"
        Extra.NO_BALL -> if (runs == 0) "nb" else "nb$runs"
        Extra.NO_BALL_BYE -> "nb${runs}b"
        Extra.NO_BALL_LEG_BYE -> "nb${runs}lb"
    }
    return when {
        !wicket -> ball
        extra == Extra.NONE && runs == 0 -> "W"
        else -> "W $ball"
    }
}

/** Scorecard dismissal, such as "c Smith b Cummins". */
fun MatchState.dismissalText(line: BattingLine): String {
    val out = line.out ?: return if (line.retiredHurt) "retired hurt" else "not out"
    val bowler = line.bowler?.let(::name).orEmpty()
    val fielder = out.fielder?.let(::name)
    return when (out.kind) {
        Dismissal.BOWLED -> "b $bowler"
        Dismissal.LBW -> "lbw b $bowler"
        Dismissal.HIT_WICKET -> "hit wicket b $bowler"
        Dismissal.CAUGHT -> if (out.fielder == line.bowler) "c & b $bowler" else "c ${fielder ?: "sub"} b $bowler"
        Dismissal.STUMPED -> "st ${fielder ?: "sub"} b $bowler"
        Dismissal.RUN_OUT -> "run out (${fielder ?: "sub"})"
        else -> out.kind.label.lowercase()
    }
}

/** Commentary line for one ball. */
fun MatchState.commentary(ball: BallRecord): String {
    val outcome = when {
        ball.wicket != null -> "OUT, ${name(ball.wicket.player)} ${ball.wicket.kind.label.lowercase()}" +
            if (ball.runs > 0) ", ${count(ball.runs, "run")} completed" else ""
        ball.extra == Extra.NONE -> when {
            ball.runs == 0 -> "no run"
            ball.boundary && ball.runs == 4 -> "FOUR"
            ball.boundary && ball.runs == 6 -> "SIX"
            else -> count(ball.runs, "run")
        }
        ball.extra == Extra.WIDE -> if (ball.runs == 0) "wide" else "${ball.runs + 1} wides"
        ball.extra == Extra.BYE -> count(ball.runs, "bye")
        ball.extra == Extra.LEG_BYE -> count(ball.runs, "leg bye")
        else -> "no-ball" + when {
            ball.runs == 0 -> ""
            ball.extra == Extra.NO_BALL -> ", ${count(ball.runs, "run")} off the bat"
            ball.extra == Extra.NO_BALL_BYE -> ", ${count(ball.runs, "bye")}"
            else -> ", ${count(ball.runs, "leg bye")}"
        }
    }
    val prefix = if (ball.freeHit) "Free hit: " else ""
    return "$prefix${name(ball.bowler)} to ${name(ball.striker)}, $outcome"
}

/** One-line match situation for lists and the scoring header. */
fun MatchState.summary(): String {
    result?.let { return it.text }
    val i = current ?: return when {
        innings.isEmpty() -> "Ready to start"
        mainInnings.size == rules.totalInnings -> "Scores level: Super Over next"
        else -> "Innings break"
    }
    val need = i.runsNeeded
    val team = teams[i.battingTeam].name
    return when {
        need != null && i.ballsLeft != null -> "$team need ${count(need, "run")} from ${count(i.ballsLeft!!, "ball")}"
        need != null -> "$team need ${count(need, "run")} to win"
        rules.isLimitedOvers || mainInnings.size == 1 -> "$team batting"
        else -> (total(i.battingTeam) - total(i.fieldingTeam)).let {
            when { it > 0 -> "$team lead by ${count(it, "run")}"; it < 0 -> "$team trail by ${count(-it, "run")}"; else -> "Scores level" }
        }
    }
}
