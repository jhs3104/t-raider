package com.traid.trading.command.domain.service

import com.traid.trading.command.domain.vo.DisclosureSignalKind
import com.traid.trading.command.domain.vo.DisclosureSignalKind.DILUTION
import com.traid.trading.command.domain.vo.DisclosureSignalKind.SHAREHOLDER_RETURN
import com.traid.trading.command.domain.vo.DisclosureSignalKind.SUPPLY_CONTRACT
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals

class DisclosureSignalKindServiceTest {
    private val fixed: List<Pair<String, DisclosureSignalKind?>> =
        listOf(
            "주요사항보고서(자기주식취득결정)" to SHAREHOLDER_RETURN,
            "자기주식취득신탁계약체결결정" to SHAREHOLDER_RETURN,
            // DART가 실제로 쓰는 이름(2026-06~12 이름별 건수 258건). ADR-0034 표의 이름은 말머리 없이 적혀 있었다.
            "주요사항보고서(자기주식취득신탁계약체결결정)" to SHAREHOLDER_RETURN,
            "주식소각결정" to SHAREHOLDER_RETURN,
            "단일판매ㆍ공급계약체결" to SUPPLY_CONTRACT,
            "단일판매ㆍ공급계약체결(자회사의주요경영사항)" to SUPPLY_CONTRACT,
            "유상증자결정" to DILUTION,
            "주요사항보고서(유상증자결정)" to DILUTION,
            "주요사항보고서(전환사채권발행결정)" to DILUTION,
            "주요사항보고서(신주인수권부사채권발행결정)" to DILUTION,
            // 정정·첨부 말머리는 새 사건이 아니다.
            "[기재정정]주요사항보고서(자기주식취득결정)" to null,
            "[첨부정정]단일판매ㆍ공급계약체결" to null,
            "[발행조건확정]주요사항보고서(전환사채권발행결정)" to null,
            "[기재정정][첨부추가]주식소각결정" to null,
            // 종속회사 희석 공시는 뺀다.
            "유상증자결정(종속회사의주요경영사항)" to null,
            "주요사항보고서(유상증자결정)(종속회사의주요경영사항)" to null,
            // 결과 보고와 철회는 새 결정이 아니다.
            "자기주식취득결과보고서" to null,
            "자기주식취득신탁계약해지결정" to null,
            "주요사항보고서(자기주식처분결정)" to null,
            // 목록에 없는 이름은 비슷해도 넣지 않는다.
            "단일판매ㆍ공급계약해지" to null,
            "영업(잠정)실적(공정공시)" to null,
            "주식소각결정(자회사의주요경영사항)" to null,
            "주요사항보고서(자기주식취득신탁계약해지결정)" to null,
            "단일판매ㆍ공급계약체결(자율공시)" to null,
            "" to null,
        )

    @Test
    fun classifiesTheFixedListExactlyAsTheAdrTable() {
        for ((name, kind) in fixed) {
            assertEquals(kind, DisclosureSignalKindService.classify(name), name)
        }
    }

    @Test
    fun whitespaceAndCompatibilityFormsAreNormalizedBeforeMatching() {
        assertEquals(SHAREHOLDER_RETURN, DisclosureSignalKindService.classify("  주식소각결정 "))
        assertEquals(SHAREHOLDER_RETURN, DisclosureSignalKindService.classify("주요사항보고서 (자기주식취득결정)"))
        assertEquals(DILUTION, DisclosureSignalKindService.classify("주요사항보고서（유상증자결정）"))
        assertEquals(null, DisclosureSignalKindService.classify("［기재정정］주식소각결정"))
        assertEquals(null, DisclosureSignalKindService.classify(" [기재정정]주식소각결정"))
    }

    @Test
    fun aDifferentMiddleDotIsADifferentNameUntilTheListIsAligned() {
        assertEquals(null, DisclosureSignalKindService.classify("단일판매·공급계약체결"))
    }

    @Test
    fun leadingTagsAreStrippedForTheNameTable() {
        assertEquals("주식소각결정", DisclosureSignalKindService.withoutLeadingTags("[기재정정][첨부추가] 주식소각결정"))
        assertEquals("주식소각결정", DisclosureSignalKindService.withoutLeadingTags("주식소각결정"))
        assertEquals("유상증자결정(종속회사의주요경영사항)", DisclosureSignalKindService.withoutLeadingTags("유상증자결정(종속회사의주요경영사항)"))
        assertEquals("단일판매·공급계약 체결", DisclosureSignalKindService.withoutLeadingTags("[기재정정]단일판매·공급계약 체결"))
        assertEquals("단일판매ㆍ공급계약체결", DisclosureSignalKindService.withoutLeadingTags("［첨부정정］단일판매ㆍ공급계약체결"))
        assertEquals(true, DisclosureSignalKindService.hasLeadingTag("[발행조건확정]주요사항보고서(전환사채권발행결정)"))
        assertEquals(false, DisclosureSignalKindService.hasLeadingTag("주요사항보고서(전환사채권발행결정)"))
    }
}
