package com.traid.news.infra

import com.traid.common.Market
import com.traid.news.command.domain.TargetPriority
import com.traid.news.infra.naver.NaverRationing
import org.junit.jupiter.api.Test
import java.time.Duration
import kotlin.test.assertEquals

class NaverRationingTest {
    @Test
    fun allowanceSplitsTheDailyLimitAcrossRunsAndIsCappedByWhatIsLeft() {
        // 10분 간격 = 하루 144번 → 20000 / 144 = 138
        assertEquals(138, NaverRationing.allowance(20000, Duration.ofMinutes(10), 20000))
        // 30분 간격 = 하루 48번 → 416
        assertEquals(416, NaverRationing.allowance(20000, Duration.ofMinutes(30), 20000))
        // 오늘 남은 호출이 더 적으면 남은 만큼만
        assertEquals(50, NaverRationing.allowance(20000, Duration.ofMinutes(10), 50))
        assertEquals(0, NaverRationing.allowance(20000, Duration.ofMinutes(10), 0))
        // 하루보다 긴 간격도 하루 1번으로 본다
        assertEquals(20000, NaverRationing.allowance(20000, Duration.ofHours(48), 20000))
        // 한도가 실행 횟수보다 작으면 내림해서 0
        assertEquals(0, NaverRationing.allowance(100, Duration.ofMinutes(10), 100))
    }

    @Test
    fun planVisitsHoldingWatchlistKeywordsBeforeIndexMembers() {
        val i1 = target("i1", "000001", Market.KR, TargetPriority.INDEX_MEMBER)
        val i2 = target("i2", "000002", Market.KR, TargetPriority.INDEX_MEMBER)
        val kw = target("금리", null, null, TargetPriority.MARKET_KEYWORD)
        val w = target("w", "000003", Market.KR, TargetPriority.WATCHLIST)
        val h = target("h", "000004", Market.KR, TargetPriority.HOLDING)
        val plan = NaverRationing.plan(listOf(i1, kw, i2, w, h), indexOffset = 0)
        assertEquals(listOf("h", "w", "금리", "i1", "i2"), plan.map { it.query })
    }

    @Test
    fun planRotatesIndexMembersFromTheOffset() {
        val members = (1..4).map { target("i$it", "00000$it", Market.KR, TargetPriority.INDEX_MEMBER) }
        val h = target("h", "000009", Market.KR, TargetPriority.HOLDING)
        assertEquals(listOf("h", "i3", "i4", "i1", "i2"), NaverRationing.plan(members + h, indexOffset = 2).map { it.query })
        // 오프셋은 구성 종목 수로 나눈 나머지로 쓴다
        assertEquals(listOf("h", "i2", "i3", "i4", "i1"), NaverRationing.plan(members + h, indexOffset = 5).map { it.query })
    }
}
