package com.traid.common

@JvmInline
value class Symbol(
    val value: String,
) {
    init {
        require(PATTERN.matches(value)) { "Invalid symbol: '$value'" }
    }

    override fun toString(): String = value

    companion object {
        private val PATTERN = Regex("^[A-Za-z0-9.\\-]{1,12}$")

        /** 한투는 국내 코드 앞에 A를 붙인다(A005930). */
        private val US_SEPARATORS = Regex("[-/_\\s]+")
        private const val KR_LENGTH = 6

        fun normalize(
            market: Market,
            raw: String,
        ): Symbol? {
            val text = raw.trim().uppercase()
            if (text.isEmpty()) return null
            val form =
                when (market) {
                    Market.KR -> {
                        val body = if (text.length == KR_LENGTH + 1 && text.startsWith("A")) text.substring(1) else text
                        if (body.all { it.isDigit() } && body.length < KR_LENGTH) body.padStart(KR_LENGTH, '0') else body
                    }
                    Market.US -> text.replace(US_SEPARATORS, ".")
                }
            return runCatching { Symbol(form) }.getOrNull()
        }

        fun parseAny(raw: String): Pair<Market, Symbol>? {
            val text = raw.trim().uppercase()
            if (text.isEmpty()) return null
            val core = if (text.length == KR_LENGTH + 1 && text.startsWith("A")) text.substring(1) else text
            val market = if (core.all { it.isDigit() }) Market.KR else Market.inferFrom(core)
            return normalize(market, text)?.let { market to it }
        }

        /** 한투는 미국 클래스 접미어를 소문자로 준다(BRKb). 그래서 대소문자를 구별하지 않는다. */
        fun same(
            market: Market,
            a: Symbol,
            b: Symbol,
        ): Boolean = a == b || normalize(market, a.value).let { it != null && it == normalize(market, b.value) }
    }
}

data class Instrument(
    val symbol: Symbol,
    val market: Market,
    val name: String,
)
