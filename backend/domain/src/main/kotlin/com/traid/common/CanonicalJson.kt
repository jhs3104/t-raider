package com.traid.common

import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDate
import java.util.UUID

/** 같은 값이면 늘 같은 글자를 낸다. input_hash가 이 글자에 달려 있어서 출력 모양을 바꾸면 해시가 달라진다. */
object CanonicalJson {
    fun write(value: Any?): String = StringBuilder().also { append(it, value) }.toString()

    private fun append(
        out: StringBuilder,
        value: Any?,
    ) {
        when (value) {
            null -> out.append("null")
            is Boolean -> out.append(value)
            is BigDecimal -> out.append(number(value))
            is Int, is Long, is Short -> out.append(value.toString())
            is Double -> {
                require(value.isFinite()) { "non-finite number" }
                out.append(number(BigDecimal.valueOf(value)))
            }
            is Float -> append(out, value.toDouble())
            is String -> string(out, value)
            is UUID, is Instant, is LocalDate -> string(out, value.toString())
            is Map<*, *> -> {
                out.append('{')
                value.entries
                    .map { (k, v) -> (k as? String ?: error("map keys must be strings")) to v }
                    .sortedBy { it.first }
                    .forEachIndexed { i, (k, v) ->
                        if (i > 0) out.append(',')
                        string(out, k)
                        out.append(':')
                        append(out, v)
                    }
                out.append('}')
            }
            is Collection<*> -> {
                out.append('[')
                value.forEachIndexed { i, v ->
                    if (i > 0) out.append(',')
                    append(out, v)
                }
                out.append(']')
            }
            else -> error("unsupported JSON value: ${value.javaClass.simpleName}")
        }
    }

    private fun number(d: BigDecimal): String {
        val s = d.stripTrailingZeros()
        return if (s.scale() < 0) s.setScale(0).toPlainString() else s.toPlainString()
    }

    private fun string(
        out: StringBuilder,
        s: String,
    ) {
        out.append('"')
        for (c in s) {
            when {
                c == '"' -> out.append("\\\"")
                c == '\\' -> out.append("\\\\")
                c == '\n' -> out.append("\\n")
                c == '\r' -> out.append("\\r")
                c == '\t' -> out.append("\\t")
                c < ' ' -> out.append("\\u%04x".format(c.code))
                else -> out.append(c)
            }
        }
        out.append('"')
    }
}
