package com.traid.trading.infra

import com.traid.support.BlankExternalKeys
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.ActiveProfiles
import org.springframework.test.context.TestPropertySource
import javax.sql.DataSource
import kotlin.test.assertTrue

/** ADR-0037 3단계: fake 프로필(H2)의 V46 뷰가 PostgreSQL 판과 같게 거른다. 설정은 FakeProfileTest와 같아서 컨텍스트를 같이 쓴다. */
@SpringBootTest
@BlankExternalKeys
@ActiveProfiles("fake")
@TestPropertySource(properties = ["traid.ollama.base-url=http://127.0.0.1:9"])
class TeamDecisionViewH2Test {
    @Autowired lateinit var jdbc: JdbcTemplate

    @Autowired lateinit var dataSource: DataSource

    private val cases get() = TeamDecisionViewCases(TeamDecisionRows(jdbc, "?"))

    @Test
    fun theFakeProfileRunsOnH2() {
        dataSource.connection.use { assertTrue(it.metaData.url.startsWith("jdbc:h2:mem:")) }
    }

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

    @Test
    fun unknownActionsAndMarketsAreDropped() = cases.unknownActionsAndMarketsAreDropped()
}
