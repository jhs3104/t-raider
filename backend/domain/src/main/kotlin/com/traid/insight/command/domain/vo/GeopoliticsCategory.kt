package com.traid.insight.command.domain.vo

enum class GeopoliticsCategory(
    val label: String,
    val keywords: List<String>,
) {
    RATES("금리", listOf("금리", "연준", "기준금리")),
    FX("환율", listOf("환율", "달러")),
    CONFLICT("전쟁·분쟁", listOf("전쟁", "분쟁", "공습", "휴전")),
    TRADE("무역·관세", listOf("관세", "무역")),
    OIL("유가", listOf("유가", "원유", "OPEC")),
    OTHER("기타", emptyList()),
}
