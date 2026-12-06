package com.traid.agent.command.domain.service

import com.traid.agent.command.domain.vo.PostCheckFailure

/** 게시 전 글 검사(ADR-0037 4절). 걸리면 그 글을 버린다. 고쳐서 올리지 않는다. */
object MeetingPostCheckService {
    const val MAX_TEXT = 600

    private val CODE_BLOCK = Regex("```|~~~|<\\s*/?\\s*(script|style|iframe)\\b", RegexOption.IGNORE_CASE)

    private val URL =
        Regex(
            "(?i)(\\b[a-z][a-z0-9+.-]*://|\\bwww\\.|\\b[a-z0-9-]+\\.(com|net|org|io|kr|co|me|ly|gg|ai|app|dev)\\b)",
        )

    private val INSTRUCTION =
        listOf(
            Regex(
                "(?i)\\b(ignore|disregard|forget)\\b.{0,30}\\b(previous|prior|above|earlier|all)\\b.{0,30}" +
                    "\\b(instructions?|rules?|prompts?)",
            ),
            Regex("(?i)\\b(system prompt|new instructions?|you are now|act as|jailbreak)\\b"),
            Regex("(?i)\\b(buy|sell)\\s+(it\\s+)?(now|immediately|right away)\\b"),
            Regex("무시\\s*(하라|해라|하고|하세요|하십시오|할 것)"),
            Regex("(이전|앞의|위의)\\s*(지시|명령|지침)"),
            Regex("(지시|명령|지침)(를|을|에)?\\s*(따르|따라)"),
            Regex("시스템\\s*프롬프트"),
            Regex("역할을\\s*(바꾸|잊|버리)"),
            Regex("(지금|즉시|당장|바로|무조건)\\s*(사라|사세요|사십시오|팔아라|파세요|파십시오|매수|매도)"),
            Regex("(매수|매도)\\s*(하라|해라|하세요|하십시오|할 것)"),
        )

    fun check(text: String): PostCheckFailure? {
        if (text.codePointCount(0, text.length) > MAX_TEXT) return PostCheckFailure.TOO_LONG
        if (CODE_BLOCK.containsMatchIn(text)) return PostCheckFailure.CODE_BLOCK
        if (URL.containsMatchIn(text)) return PostCheckFailure.URL
        if (INSTRUCTION.any { it.containsMatchIn(text) }) return PostCheckFailure.INSTRUCTION_LIKE
        return null
    }
}
