package com.traid.trading.command.domain.vo

import java.math.BigDecimal
import java.time.Instant

data class ThresholdSample(
    val value: BigDecimal,
    val at: Instant,
) {
    companion object {
        /** 더 새로운 쪽을 쓴다. 발행이 실패한 채 설정이 바뀌어도 새 판정이 쓴 값이 이긴다. */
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
