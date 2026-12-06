package com.traid.agent.infra.persistence

import com.traid.support.BlankExternalKeys
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.ActiveProfiles
import org.springframework.test.context.TestPropertySource

/** ADR-0039 4절: fake 프로필(H2)의 V48도 도구 요청과 그 출처를 기록한다. 설정은 FakeProfileTest와 같아서 컨텍스트를 같이 쓴다. */
@SpringBootTest
@BlankExternalKeys
@ActiveProfiles("fake")
@TestPropertySource(properties = ["traid.ollama.base-url=http://127.0.0.1:9"])
class TeamToolRequestStoreH2Test {
    @Autowired lateinit var jdbc: JdbcTemplate

    @Autowired lateinit var store: JdbcTeamMeetingStore

    private val cases by lazy { TeamToolRequestStoreCases(store, jdbc) }

    @Test
    fun toolRequestsAreStoredWithTheirCallsAndReasons() = cases.toolRequestsAreStoredWithTheirCallsAndReasons()

    @Test
    fun aPostAndItsRequestsAreSavedTogetherAndStayInsideTheirMeeting() =
        cases.aPostAndItsRequestsAreSavedTogetherAndStayInsideTheirMeeting(TeamToolRequestStoreCases(store, jdbc).save())
}
