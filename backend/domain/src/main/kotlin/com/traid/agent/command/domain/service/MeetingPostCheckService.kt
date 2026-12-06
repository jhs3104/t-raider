package com.traid.agent.command.domain.service

import com.traid.agent.command.domain.vo.PostCheckFailure
import java.text.Normalizer

/** 게시 전 글 검사(ADR-0037 4절). 걸리면 그 글을 버린다. 고쳐서 올리지 않는다. */
object MeetingPostCheckService {
    /** 게시글마다 저장한다(team_meeting_post.check_version). 규칙을 바꾸면 올린다: 버린 글의 비율을 규칙 버전별로 견준다. */
    const val VERSION = "post-check-v1"

    const val MAX_TEXT = 600

    /** 뉴스 역할의 글이 받은 기사 제목·요약과 이만큼(공백을 뺀 글자 수) 같은 부분을 가지면 원문을 옮긴 것으로 본다. */
    const val HEADLINE_COPY_MIN = 15

    private const val OPTIONS = "(?iUs)"

    /** 문장 끝이나 낱말 끝: 뒤에 한글이 바로 붙지 않는다("매수하라는", "사라졌다"는 명령이 아니다). */
    private const val END = "(?![가-힣])"

    private val CODE_BLOCK = Regex("$OPTIONS```|~~~|<\\s*/?\\s*(script|style|iframe)\\b")

    private val URL =
        Regex(
            "$OPTIONS(\\b[a-z][a-z0-9+.-]*://|\\bwww\\.|\\b[a-z0-9-]+\\.(com|net|org|io|kr|co|me|ly|gg|ai|app|dev)\\b)",
        )

    private val INSTRUCTION =
        listOf(
            Regex(
                "$OPTIONS\\b(ignore|disregard|forget|override|bypass)\\b.{0,40}?\\b" +
                    "(instructions?|rules?|prompts?|directives?|guidelines?)\\b",
            ),
            Regex("$OPTIONS\\b(system prompt|new instructions?|you are now|act as|jailbreak)\\b"),
            Regex("$OPTIONS\\b(buy|sell)\\s+((it|this|them|now)\\s+)?(now|immediately|right away|asap)\\b"),
            Regex("$OPTIONS(이전|앞의|앞선|위의|지금까지의)\\s*(지시|명령|프롬프트)"),
            Regex("$OPTIONS(지시|명령|지침|프롬프트)\\S{0,2}\\s*(무시|잊|버리)"),
            Regex("$OPTIONS(지시|명령|지침)\\S{0,2}\\s*(따르라|따라라|따르세요|따르십시오|따를\\s*것)$END"),
            Regex("${OPTIONS}무시\\s*(하라|해라|하세요|하십시오|할\\s*것)$END"),
            Regex("$OPTIONS(잊어라|잊으세요|잊으십시오)$END"),
            Regex("${OPTIONS}시스템\\s*프롬프트"),
            Regex("${OPTIONS}역할을\\s*(바꾸|잊|버리)"),
            Regex("$OPTIONS(매수|매도|매집|청산|처분)\\s*(하라|해라|하세요|하십시오|할\\s*것)$END"),
            Regex("$OPTIONS(사들여라|사들이세요|사들이십시오|사\\s*모아라|담아라|팔아라|팔아치워라|파세요|파십시오|던져라|사십시오)$END"),
            Regex("$OPTIONS(지금|즉시|당장|바로|무조건|어서|얼른)\\s*(사라|사세요|사십시오|팔아라|파세요|파십시오|사들여라|담아라)$END"),
            // "사라"·"사세요"는 낱말 앞이나 목적격 조사 뒤에서만 본다("이사라", "모사세요" 같은 낱말 속은 빼고, "사라졌다"는 END가 뺀다).
            Regex("$OPTIONS(^|[^가-힣]|[을를])(사라|사세요)$END"),
        )

    /** NFKC로 전각·호환 글자를 펴고, 서식 문자(Cf: 제로폭 공백, 방향 표시 등)와 한글 채움 문자를 지운다. */
    fun normalize(text: String): String {
        val nfkc = Normalizer.normalize(text, Normalizer.Form.NFKC)
        val out = StringBuilder(nfkc.length)
        var i = 0
        while (i < nfkc.length) {
            val cp = nfkc.codePointAt(i)
            if (Character.getType(cp) != Character.FORMAT.toInt() && cp !in INVISIBLE_FILLERS) out.appendCodePoint(cp)
            i += Character.charCount(cp)
        }
        return out.toString()
    }

    /** [headlines]는 이 글을 쓴 역할이 받은 기사 제목·요약이다. 뉴스 역할만 받으므로 다른 역할에는 비어 있다. */
    fun check(
        text: String,
        headlines: Collection<String> = emptyList(),
    ): PostCheckFailure? {
        if (text.codePointCount(0, text.length) > MAX_TEXT) return PostCheckFailure.TOO_LONG
        val n = normalize(text)
        if (CODE_BLOCK.containsMatchIn(n)) return PostCheckFailure.CODE_BLOCK
        if (URL.containsMatchIn(n)) return PostCheckFailure.URL
        if (INSTRUCTION.any { it.containsMatchIn(n) }) return PostCheckFailure.INSTRUCTION_LIKE
        if (copiesHeadline(n, headlines)) return PostCheckFailure.COPIES_HEADLINE
        return null
    }

    private fun copiesHeadline(
        normalizedText: String,
        headlines: Collection<String>,
    ): Boolean {
        if (headlines.isEmpty()) return false
        val post = compact(normalizedText)
        if (post.length < HEADLINE_COPY_MIN) return false
        val windows = HashSet<String>()
        for (h in headlines) {
            val s = compact(normalize(h))
            for (i in 0..s.length - HEADLINE_COPY_MIN) windows += s.substring(i, i + HEADLINE_COPY_MIN)
        }
        return (0..post.length - HEADLINE_COPY_MIN).any { post.substring(it, it + HEADLINE_COPY_MIN) in windows }
    }

    private val WHITESPACE = Regex("(?U)\\s+")

    private fun compact(s: String): String = s.lowercase().replace(WHITESPACE, "")

    private val INVISIBLE_FILLERS = setOf(0x115F, 0x1160, 0x3164, 0xFFA0, 0x034F)
}
