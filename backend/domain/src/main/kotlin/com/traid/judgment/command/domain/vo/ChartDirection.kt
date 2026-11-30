package com.traid.judgment.command.domain.vo

/** 차트 판정이 내놓는 앞으로 5거래일의 방향. */
enum class ChartDirection(
    val label: String,
) {
    UP("상승"),
    DOWN("하락"),
    NEUTRAL("중립"),
}
