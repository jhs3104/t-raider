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

        /**
         * 종목 코드를 비교용 한 가지 모양으로 맞춘다. 판정의 종목과 지수 구성 종목은 출처가 달라서 모양이 다를 수 있다.
         * - 국내: 대문자, 한투 접두어 `A`(A005930) 제거, 숫자만이면 6자리로 0을 채운다.
         * - 미국: 대문자, 클래스 구분자 `-` `/` `_` 공백을 `.`으로 바꾼다(BRK-B, BRK/B -> BRK.B).
         * 코드 모양이 아니면 null이다.
         */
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

        /**
         * 시장을 모르는 코드를 시장과 함께 맞춘다. 숫자만이면(앞의 0이 빠진 것까지) 국내, 아니면 [Market.inferFrom]이 정한다.
         * 한투 접두어(A005930)는 떼고 시장을 짐작한다. 코드 모양이 아니면 null이다.
         */
        fun parseAny(raw: String): Pair<Market, Symbol>? {
            val text = raw.trim().uppercase()
            if (text.isEmpty()) return null
            val core = if (text.length == KR_LENGTH + 1 && text.startsWith("A")) text.substring(1) else text
            val market = if (core.all { it.isDigit() }) Market.KR else Market.inferFrom(core)
            return normalize(market, text)?.let { market to it }
        }

        /**
         * 같은 종목인가: 코드가 같거나, [market]의 모양으로 맞추면 같다. 그 시장의 규칙만 쓴다.
         * 국내는 6자리 0 채움과 한투 접두어 `A`(7자), 미국은 `-` `/` `_` 공백을 `.`으로 바꾸고 접두어는 떼지 않는다.
         * 대소문자는 두 시장 모두 구별하지 않는다([normalize]가 대문자로 맞춘다): 미국 클래스 접미어의 소문자 표기(한투 `BRKb`)는
         * 저장하기 전에 `BRK.B`로 바뀌므로 여기서는 `BRKb`, `brk-b`, `BRK.B`를 같은 종목으로 본다. 미국 티커는 원래 대문자뿐이라 충돌이 없다.
         */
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
