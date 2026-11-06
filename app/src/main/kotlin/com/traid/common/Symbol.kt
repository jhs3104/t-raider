package com.traid.common

@JvmInline
value class Symbol(
    val value: String,
) {
    init {
        require(PATTERN.matches(value)) { "Invalid symbol: '$value'" }
    }

    override fun toString(): String = value

    private companion object {
        val PATTERN = Regex("^[A-Za-z0-9.\\-]{1,12}$")
    }
}

data class Instrument(
    val symbol: Symbol,
    val market: Market,
    val name: String,
)
