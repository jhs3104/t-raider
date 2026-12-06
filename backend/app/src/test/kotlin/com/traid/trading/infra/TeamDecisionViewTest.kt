package com.traid.trading.infra

import com.traid.support.DbTest
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.jdbc.core.JdbcTemplate

/** ADR-0037 1절, 3단계: 엔진이 팀 결정을 읽는 계약 뷰 trading_team_decision_v(V46, PostgreSQL 판). */
class TeamDecisionViewTest : DbTest() {
    @Autowired lateinit var jdbc: JdbcTemplate

    private val cases get() = TeamDecisionViewCases(TeamDecisionRows(jdbc, "cast(? as jsonb)"))

    @Test
    fun onlyAcceptedDecisionsAreRead() = cases.onlyAcceptedDecisionsAreRead()

    @Test
    fun onlyDecisionsDecidedByAsOfAndStillValidAreRead() = cases.onlyDecisionsDecidedByAsOfAndStillValidAreRead()

    @Test
    fun buysOfABudgetExceededDecisionAreLeftOut() = cases.buysOfABudgetExceededDecisionAreLeftOut()

    @Test
    fun itemsOfAnotherMarketAreLeftOut() = cases.itemsOfAnotherMarketAreLeftOut()

    @Test
    fun unreadableSymbolsAreDropped() = cases.unreadableSymbolsAreDropped()
}
