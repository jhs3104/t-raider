package com.traid.trading.command.domain.vo

import java.math.BigDecimal
import java.time.Instant

/** 판단 보류 기준값 하나와 그 값이 정해진 시각. */
data class ThresholdSample(
    val value: BigDecimal,
    val at: Instant,
) {
    companion object {
        /**
         * app이 남긴 값(갱신 시각)과 가장 최근 판정에 저장된 값(판정 시각) 중 더 새로운 쪽. 시각이 같으면 app이 남긴 값이다.
         * 발행이 실패한 채 설정이 바뀌어도 새 판정이 쓴 값이 이긴다. 둘 다 없으면 null이다.
         */
        fun newest(
            published: ThresholdSample?,
            latestJudged: ThresholdSample?,
        ): ThresholdSample? =
            when {
                published == null -> latestJudged
                latestJudged == null -> published
                latestJudged.at.isAfter(published.at) -> latestJudged
                else -> published
            }
    }
}
