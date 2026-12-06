package com.traid.agent.command.application

import com.traid.agent.command.domain.entity.AgentMessage
import com.traid.agent.command.domain.repository.AgentMessageRepository
import com.traid.agent.command.domain.vo.EventMeetingLimits
import com.traid.agent.command.domain.vo.MeetingTriggerKind
import com.traid.common.Market
import com.traid.common.Symbol
import com.traid.judgment.query.JudgmentQuery
import com.traid.market.query.CandlePageView
import com.traid.market.query.CandleView
import com.traid.market.query.IndexQuoteView
import com.traid.market.query.MarketQuery
import com.traid.news.query.ClusterKindView
import com.traid.news.query.EventClusterQuery
import com.traid.news.query.EventClusterView
import com.traid.trading.query.PaperBookView
import com.traid.trading.query.PositionView
import io.mockk.mockk
import org.junit.jupiter.api.Test
import java.math.BigDecimal
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import kotlin.test.assertEquals

/** 미국 보유 종목의 전일 종가. 토스 일봉의 timestamp는 뉴욕 자정(UTC로 겨울 05:00Z, 서머타임 04:00Z)이다(external-apis.md). */
class MeetingTriggerScannerTest {
    private val aapl = Symbol("AAPL")
    private val candleCalls = mutableListOf<Int>()
    private var bars = emptyList<CandleView>()

    private val market =
        object : MarketQuery by mockk() {
            override fun indexBoard() = emptyList<IndexQuoteView>()

            override fun instrumentCandlePage(
                symbol: Symbol,
                interval: String,
                count: Int,
                before: Instant?,
            ): CandlePageView {
                assertEquals("1d", interval)
                candleCalls += count
                return CandlePageView(bars, null)
            }
        }

    private val messages =
        object : AgentMessageRepository by mockk() {
            override fun disclosuresSince(since: Instant) = emptyList<AgentMessage>()
        }

    private val clusters =
        object : EventClusterQuery by mockk() {
            override fun openedSince(
                since: Instant,
                kind: ClusterKindView?,
                marketWide: Boolean?,
            ) = emptyList<EventClusterView>()
        }

    private val scanner =
        MeetingTriggerScanner(messages, clusters, mockk<JudgmentQuery>(), market, EventMeetingLimits(), Duration.ofMinutes(30))

    private fun bar(
        at: String,
        close: String,
    ) = CandleView(Instant.parse(at), BigDecimal(close), BigDecimal(close), BigDecimal(close), BigDecimal(close), BigDecimal.ONE)

    private fun position(last: String) =
        PositionView(
            PaperBookView.TEAM,
            aapl.value,
            Market.US,
            1,
            BigDecimal("100"),
            BigDecimal(last),
            null,
            Instant.parse("2026-06-01T14:00:00Z"),
            "team",
            BigDecimal("95"),
        )

    private fun previousCloseOn(
        sessionDate: LocalDate,
        now: Instant,
    ): Any? =
        scanner
            .scan(Market.US, sessionDate, now, true, setOf(aapl), listOf(position("105")))
            .single { it.kind == MeetingTriggerKind.PRICE_MOVE }
            .values["previousClose"]

    @Test
    fun aWinterUsBarAtFiveUtcIsThatNewYorkSessionDate() {
        // 오늘(12월 3일) 봉은 진행 중이라 빼고, 12월 2일 봉의 종가가 전일 종가다.
        bars = listOf(bar("2026-12-03T05:00:00Z", "104"), bar("2026-12-02T05:00:00Z", "100"), bar("2026-12-01T05:00:00Z", "90"))
        assertEquals(BigDecimal("100"), previousCloseOn(LocalDate.of(2026, 12, 3), Instant.parse("2026-12-03T16:00:00Z")))
    }

    @Test
    fun aSummerUsBarAtFourUtcIsThatNewYorkSessionDate() {
        // 고정 -05:00으로 바꾸면 7월 2일 봉이 7월 1일이 되어 전일 종가가 104로 틀린다.
        bars = listOf(bar("2026-07-02T04:00:00Z", "104"), bar("2026-07-01T04:00:00Z", "100"), bar("2026-06-30T04:00:00Z", "90"))
        assertEquals(BigDecimal("100"), previousCloseOn(LocalDate.of(2026, 7, 2), Instant.parse("2026-07-02T15:00:00Z")))
        // 히트맵과 같이 최근 일봉 5개만 받는다.
        assertEquals(listOf(5), candleCalls)
    }
}
