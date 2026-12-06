package com.traid.agent.infra.persistence

import com.traid.support.BlankExternalKeys
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.ActiveProfiles
import org.springframework.test.context.TestPropertySource

/** ADR-0038 5절: fake 프로필(H2)의 V47도 사건 회의를 하루 여러 번 넣고 사건을 기록한다. 설정은 FakeProfileTest와 같아서 컨텍스트를 같이 쓴다. */
@SpringBootTest
@BlankExternalKeys
@ActiveProfiles("fake")
@TestPropertySource(properties = ["traid.ollama.base-url=http://127.0.0.1:9"])
class EventMeetingStoreH2Test {
    @Autowired lateinit var jdbc: JdbcTemplate

    @Autowired lateinit var store: JdbcTeamMeetingStore

    private val cases by lazy { EventMeetingStoreCases(store, jdbc) }

    @Test
    fun eventMeetingsAreHeldManyTimesADayWithTheirTriggersAndDelay() = cases.eventMeetingsAreHeldManyTimesADayWithTheirTriggersAndDelay()

    @Test
    fun skippedTriggersAreRecordedWithTheirReasonAndCountAsRecorded() = cases.skippedTriggersAreRecordedWithTheirReasonAndCountAsRecorded()

    @Test
    fun theEventHistoryCountsTodaysEventMeetingsTheLastEndAndEachSubjectsLastMeeting() =
        cases.theEventHistoryCountsTodaysEventMeetingsTheLastEndAndEachSubjectsLastMeeting()

    @Test
    fun onlyMeetingsWithoutAHoldingsEventCountAsOtherMeetings() = cases.onlyMeetingsWithoutAHoldingsEventCountAsOtherMeetings()
}
