package com.traid.market.infra.client

import com.traid.common.Symbol
import com.traid.market.command.application.ConstituentSnapshot
import com.traid.market.command.domain.entity.IndexConstituent
import java.io.ByteArrayInputStream
import java.util.zip.ZipInputStream

/**
 * 한투 코스피 종목 마스터(`kospi_code.mst.zip`)에서 코스피200 편입 종목을 뽑는다. 새 출처가 아니라 상장 종목 갱신이 받는 파일과 같다.
 * 뒷부분 고정 227자의 필드 위치는 공식 저장소 `stocks_info/kis_kospi_code_mst.py`의 field_specs와 `종목마스터정보(코스피).h`로 확인했다
 * (2026-11-10, docs/reference/external-apis.md "코스피200 구성"):
 * 0~2 증권그룹(ST=주권), 18번째 글자 KOSPI200 섹터업종(0=해당없음, 그 외 편입), 끝에서 다섯째 필드 전일기준 시가총액(억원, 9자).
 * 비중 = 편입 종목 시가총액의 몫(%)이다. 유동비율을 반영한 지수 공식 비중이 아니다.
 */
object Kospi200Master {
    private const val PERCENT = 100.0
    private const val REAR = 227
    private const val SHORT_CODE_END = 9
    private const val NAME_START = 21
    private const val GROUP_END = 2
    private const val SECTOR_AT = 18
    private const val CAP_LENGTH = 9
    private const val AFTER_CAP = 3 + 1 + 1 + 1 // 그룹사코드 3, 회사신용한도초과·담보대출가능·대주가능 각 1

    /** 코스피200 섹터업종 코드(한 글자) → 이름. `종목마스터정보(코스피).h`의 주석 그대로다. */
    val SECTORS =
        mapOf(
            '1' to "건설",
            '2' to "중공업",
            '3' to "철강소재",
            '4' to "에너지화학",
            '5' to "정보통신",
            '6' to "금융",
            '7' to "필수소비재",
            '8' to "자유소비재",
            '9' to "산업재",
            'A' to "건강관리",
            'B' to "커뮤니케이션서비스",
        )

    const val SOURCE = "KOSPI200 편입 종목: 한투 종목 마스터(kospi_code.mst), 비중은 시가총액 기준(유동비율 미반영)"

    fun parse(zipBytes: ByteArray): ConstituentSnapshot {
        val text =
            ZipInputStream(ByteArrayInputStream(zipBytes)).use { zip ->
                generateSequence { zip.nextEntry }.firstOrNull { !it.isDirectory }?.let { String(zip.readBytes(), charset("MS949")) }
            } ?: error("코스피 마스터 zip이 비어 있다")
        val raw =
            text
                .lineSequence()
                .mapNotNull(::parseLine)
                .distinctBy { it.symbol }
                .toList()
        val total = raw.sumOf { it.weight ?: 0.0 }
        val items = raw.map { it.copy(weight = (it.weight ?: 0.0) / total * PERCENT) }
        return ConstituentSnapshot(items, SOURCE, null)
    }

    private fun parseLine(line: String): IndexConstituent? {
        if (line.length <= REAR + NAME_START) return null
        val rearStart = line.length - REAR
        val rear = line.substring(rearStart)
        if (rear.substring(0, GROUP_END) != "ST") return null
        val sector = SECTORS[rear[SECTOR_AT]] ?: return null
        val capStart = REAR - AFTER_CAP - CAP_LENGTH
        val cap =
            rear
                .substring(capStart, capStart + CAP_LENGTH)
                .trim()
                .toLongOrNull()
                ?.takeIf { it > 0 } ?: return null
        val symbol = runCatching { Symbol(line.substring(0, SHORT_CODE_END).trim()) }.getOrNull() ?: return null
        val name = line.substring(NAME_START, rearStart).trim().ifEmpty { return null }
        return IndexConstituent(symbol, name, sector, cap.toDouble()) // 시가총액(억원). parse에서 합이 100이 되게 바꾼다
    }
}
