package com.traid.market.infra

import com.traid.market.command.application.GlobalIndicatorBoardService
import com.traid.market.command.domain.vo.GlobalIndicatorId
import com.traid.market.infra.client.FredIndicatorProvider
import com.traid.market.infra.client.TossIndicatorProvider
import com.traid.market.infra.client.UpbitIndicatorProvider
import com.traid.support.config.TraidProperties
import com.traid.support.http.HttpClients
import com.traid.support.toss.TossClient
import org.junit.jupiter.api.Test
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull

class UnconfiguredIndicatorsTest {
    @Test
    fun unconfiguredWhenKeysBlank() {
        val clock = Clock.fixed(Instant.parse("2026-11-07T02:00:00Z"), ZoneOffset.UTC)
        val toss = TraidProperties.Toss()
        val providers =
            listOf(
                TossIndicatorProvider(TossClient(toss, HttpClients.restClient(toss.baseUrl), clock), clock),
                FredIndicatorProvider(TraidProperties.Fred(), clock),
                UpbitIndicatorProvider(TraidProperties.Upbit(enabled = false), clock),
            )
        val board = GlobalIndicatorBoardService(providers, clock).board()
        assertEquals(GlobalIndicatorId.entries, board.map { it.id })
        assertFalse(board.any { it.configured })
        assertEquals(setOf("출처 미설정"), board.map { it.source }.toSet())
        assertEquals(true, board.all { it.value == null })
        assertNull(board.first().asOf)
    }
}
