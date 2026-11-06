package com.traid.news.infra.naver

import com.traid.news.command.domain.CollectionTarget
import com.traid.news.command.domain.TargetPriority
import java.time.Duration

/**
 * 네이버 하루 호출 한도를 수집 실행마다 나눠 쓰는 규칙.
 *
 * - 실행당 허용량 = 하루 한도 / 하루 실행 횟수(86400초 / 수집 간격, 최소 1)를 내림한 값. 오늘 남은 호출보다 많을 수 없다.
 * - 방문 순서: 보유 → 관심 → 시장 키워드를 먼저(허용량이 되면 전부), 그다음 지수 구성 종목을 실행마다 이어서 돌아가며.
 */
internal object NaverRationing {
    private const val SECONDS_PER_DAY = 86_400L

    fun allowance(
        dailyCallLimit: Int,
        interval: Duration,
        remainingToday: Int,
    ): Int {
        val runsPerDay = (SECONDS_PER_DAY / interval.seconds.coerceAtLeast(1)).coerceAtLeast(1)
        val perRun = (dailyCallLimit / runsPerDay).toInt()
        return minOf(perRun, remainingToday).coerceAtLeast(0)
    }

    /** indexOffset은 이번 실행에서 처음 볼 지수 구성 종목의 자리(구성 종목 수로 나눈 나머지). */
    fun plan(
        targets: List<CollectionTarget>,
        indexOffset: Int,
    ): List<CollectionTarget> {
        val first =
            targets
                .filter { it.priority != TargetPriority.INDEX_MEMBER }
                .sortedBy { FIRST_ORDER.indexOf(it.priority) }
        val members = targets.filter { it.priority == TargetPriority.INDEX_MEMBER }
        if (members.isEmpty()) return first
        val start = Math.floorMod(indexOffset, members.size)
        return first + members.drop(start) + members.take(start)
    }

    private val FIRST_ORDER = listOf(TargetPriority.HOLDING, TargetPriority.WATCHLIST, TargetPriority.MARKET_KEYWORD)
}
