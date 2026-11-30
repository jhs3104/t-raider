package com.traid.judgment.command.domain.vo

enum class Verdict(
    val label: String,
    val wire: String,
) {
    POSITIVE("호재", "positive"),
    NEGATIVE("악재", "negative"),
    NEUTRAL("중립", "neutral"),
}
