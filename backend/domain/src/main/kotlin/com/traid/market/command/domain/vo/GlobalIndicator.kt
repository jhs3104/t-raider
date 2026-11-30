package com.traid.market.command.domain.vo

import com.traid.common.SessionStatus
import java.math.BigDecimal
import java.time.Instant

/** 선언 순서가 화면의 묶음 순서다. */
enum class IndicatorGroup(
    val label: String,
) {
    US_RISK("미국 위험 신호"),
    RATES_FX("금리 · 환율"),
    KR_INDEX("국내 지수"),
    COMMODITY_CRYPTO("원자재 · 코인"),
}

/** 선언 순서가 화면 순서다. 대신 쓴 ETF와 일별 값은 note에 사실대로 적는다. */
enum class GlobalIndicatorId(
    val label: String,
    val group: IndicatorGroup,
    val unit: String,
    val note: String?,
) {
    NASDAQ100("나스닥100", IndicatorGroup.US_RISK, "$", "QQQ ETF로 대신"),
    SEMICONDUCTOR("반도체", IndicatorGroup.US_RISK, "$", "SOX 지수 대신 SOXX ETF"),
    VIX("VIX 변동성", IndicatorGroup.US_RISK, "pt", "FRED 일별 종가"),
    US_10Y("미 10년물 금리", IndicatorGroup.RATES_FX, "%", "FRED 일별"),
    US_2Y("미 2년물 금리", IndicatorGroup.RATES_FX, "%", "FRED 일별"),
    KR_BOND_3Y("한국 국채 3년", IndicatorGroup.RATES_FX, "%", "일별"),
    KR_BOND_10Y("한국 국채 10년", IndicatorGroup.RATES_FX, "%", "일별"),
    DOLLAR("달러", IndicatorGroup.RATES_FX, "$", "달러 인덱스 대신 UUP ETF"),
    USD_KRW("원/달러 환율", IndicatorGroup.RATES_FX, "원", "토스 참고 환율"),
    KOSPI("코스피", IndicatorGroup.KR_INDEX, "pt", null),
    KOSDAQ("코스닥", IndicatorGroup.KR_INDEX, "pt", null),
    KOREA_ETF("한국 ETF (EWY)", IndicatorGroup.KR_INDEX, "$", "미국 상장 한국 ETF · 환율 포함"),
    GOLD("금", IndicatorGroup.COMMODITY_CRYPTO, "$", "GLD ETF로 대신"),
    OIL("WTI 유가", IndicatorGroup.COMMODITY_CRYPTO, "$", "USO ETF로 대신"),
    BITCOIN("비트코인", IndicatorGroup.COMMODITY_CRYPTO, "원", "업비트 원화 · 24시간 거래"),
    ETHEREUM("이더리움", IndicatorGroup.COMMODITY_CRYPTO, "원", "업비트 원화 · 24시간 거래"),
}

/** INTRADAY는 분 단위 추세선, DAILY는 일별 값이다. */
enum class Granularity { INTRADAY, DAILY }

data class SeriesPoint(
    val time: Instant,
    val value: BigDecimal,
)

/**
 * 글로벌 지표 카드 한 장. changeRate는 소수 비율(0.0084 = 0.84%)이고 금리(%)는 null이다(change가 %p 차이).
 * configured=false는 출처가 설정되지 않은 것이고, configured=true인데 value가 null이면 조회에 실패한 것이다.
 */
data class GlobalIndicatorSnapshot(
    val id: GlobalIndicatorId,
    val value: BigDecimal?,
    val change: BigDecimal?,
    val changeRate: BigDecimal?,
    val asOf: Instant?,
    val granularity: Granularity,
    /** 오래된 것부터. */
    val series: List<SeriesPoint>,
    val source: String,
    val configured: Boolean,
    /** 시장 상태. 장이 없는 지표(FRED, 환율, 코인)는 null. */
    val status: SessionStatus? = null,
    /** 카드에 적는 주석. 기본은 id.note이고, 실제 지수처럼 주석이 필요 없으면 null을 넣는다. */
    val note: String? = DEFAULT_NOTE,
) {
    /** 출처가 대신 쓴 값이면 그 사실을, 아니면 지표 기본 주석을 돌려준다. */
    fun displayNote(): String? = if (note === DEFAULT_NOTE) id.note else note

    companion object {
        /** 참조 비교용 표식. 값이 아니라 "기본값을 쓴다"는 뜻이다. */
        private val DEFAULT_NOTE: String = String(charArrayOf('d', 'e', 'f', 'a', 'u', 'l', 't'))

        const val UNCONFIGURED_SOURCE = "출처 미설정"
        const val FAILED_SOURCE = "조회 실패"

        fun unconfigured(id: GlobalIndicatorId) =
            GlobalIndicatorSnapshot(id, null, null, null, null, Granularity.DAILY, emptyList(), UNCONFIGURED_SOURCE, false)

        fun failed(id: GlobalIndicatorId) =
            GlobalIndicatorSnapshot(id, null, null, null, null, Granularity.DAILY, emptyList(), FAILED_SOURCE, true)
    }
}
