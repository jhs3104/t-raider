package com.traid.trading.command.domain.service

import com.traid.trading.command.domain.vo.DisclosureSignalKind
import java.text.Normalizer

/**
 * DART `report_nm`을 공시 종류로 나눈다(ADR-0034 1절). 같은 입력이면 같은 결과다.
 * 이름은 NFKC와 공백 제거만 한 뒤 목록과 똑같아야 한다. 비슷한 이름을 키워드로 넓혀 잡지 않는다.
 * 목록은 1단계의 이름별 건수만 보고 맞추고, 수익률을 본 뒤에는 바꾸지 않는다(ADR-0034).
 */
object DisclosureSignalKindService {
    /** 아래 이름 목록이나 정규화를 바꾸면 올린다. 저장한 공시에 남고, 2단계 채점은 지금 버전의 행만 읽는다. */
    const val RULE_VERSION = "disclosure-kinds-v2"

    private val NAMES: Map<String, DisclosureSignalKind> =
        mapOf(
            "주요사항보고서(자기주식취득결정)" to DisclosureSignalKind.SHAREHOLDER_RETURN,
            "자기주식취득신탁계약체결결정" to DisclosureSignalKind.SHAREHOLDER_RETURN,
            // v2: DART가 실제로 쓰는 이름. 1단계 이름별 건수에서 맞춘 표기 차이다(ADR-0034 1절).
            "주요사항보고서(자기주식취득신탁계약체결결정)" to DisclosureSignalKind.SHAREHOLDER_RETURN,
            "주식소각결정" to DisclosureSignalKind.SHAREHOLDER_RETURN,
            "단일판매ㆍ공급계약체결" to DisclosureSignalKind.SUPPLY_CONTRACT,
            "단일판매ㆍ공급계약체결(자회사의주요경영사항)" to DisclosureSignalKind.SUPPLY_CONTRACT,
            "유상증자결정" to DisclosureSignalKind.DILUTION,
            "주요사항보고서(유상증자결정)" to DisclosureSignalKind.DILUTION,
            "주요사항보고서(전환사채권발행결정)" to DisclosureSignalKind.DILUTION,
            "주요사항보고서(신주인수권부사채권발행결정)" to DisclosureSignalKind.DILUTION,
        ).mapKeys { normalize(it.key) }

    private val LEADING_TAG = Regex("""^\s*[\[［][^\]］]*[\]］]""")

    /** `[기재정정]`, `[첨부정정]`, `[발행조건확정]` 같은 말머리가 붙은 공시는 새 사건이 아니라서 신호가 아니다. */
    fun classify(reportName: String): DisclosureSignalKind? {
        val normalized = normalize(reportName)
        if (normalized.startsWith("[")) return null
        return NAMES[normalized]
    }

    fun normalize(reportName: String): String = Normalizer.normalize(reportName, Normalizer.Form.NFKC).filterNot { it.isWhitespace() }

    fun hasLeadingTag(reportName: String): Boolean = normalize(reportName).startsWith("[")

    /** 이름별 건수 표에 쓴다. 말머리를 모두 떼고 앞뒤 공백만 지운다. 정규화하지 않아 표기 차이(공백, 가운뎃점)가 그대로 보인다. */
    fun withoutLeadingTags(reportName: String): String {
        var rest = reportName
        while (true) {
            val match = LEADING_TAG.find(rest) ?: return rest.trim()
            rest = rest.substring(match.range.last + 1)
        }
    }
}
