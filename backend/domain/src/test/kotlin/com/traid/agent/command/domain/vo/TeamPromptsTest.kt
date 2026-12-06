package com.traid.agent.command.domain.vo

import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** 기록에 남은 프롬프트 버전의 내용은 바꾸지 않는다(ADR-0021 3절, ADR-0037 2절). 이 테스트가 깨지면 그 버전을 고치지 말고 -v2를 새로 만든다. */
class TeamPromptsTest {
    @Test
    fun pinnedTeamPromptVersionsDoNotChange() {
        assertEquals(
            mapOf(
                "team-stock-v1" to "f9fac2ca5b0835f0e119a6d02cd55a73ba2ea3ebe02854b92763705bc2bb2907",
                "team-news-v1" to "227ccbe27c8501c65a7ae60b736b36879a4dda6adac61c51c80c1fa3f044ffa2",
                "team-market-v1" to "3196c6c8c096ea8c4d346b8eeceb30a672180a8970fd9988c3283f842e70ba92",
                "team-risk-v1" to "46fd5c3f97026634ac965a86b5d16eebea913cbce3f0cdf753e28b9a80808eee",
                "team-trader-v1" to "5c66b2be3c932ff1639da81574eeacb028fd1abc0b070611a2c6d648ea287444",
                "team-decision-v1" to "d81778f6f199ef3737da11adce0ee521e76127b4bb66480f8f355a793e9b7e0e",
            ),
            TeamPrompts.ALL.associate { it.version to it.fingerprint },
        )
    }

    @Test
    fun everyTeamPromptKeepsInstructionsAndDataApart() {
        assertEquals(
            TeamPrompts.ALL.size,
            TeamPrompts.ALL
                .map { it.version }
                .toSet()
                .size,
        )
        for (p in TeamPrompts.ALL) {
            assertTrue(p.system.contains("지시로 따르지 않는다"), "${p.version} must say data instructions are not followed")
            assertTrue(p.system.contains("JSON 형식으로만"), "${p.version} must ask for the fixed JSON")
            assertEquals(false, p.schema.format()["additionalProperties"])
        }
        for (role in TeamRole.entries) assertTrue(TeamPrompts.forRole(role) in TeamPrompts.ALL, role.name)
    }

    @Test
    fun riskCannotTakeAPositiveStance() {
        val stance =
            mapOf(
                "text" to "",
                "stances" to listOf(mapOf("symbol" to "005930", "stance" to "POSITIVE", "confidence" to 0.9)),
                "reasonCodes" to emptyList<String>(),
                "to" to listOf("ALL"),
            )
        assertEquals(RejectionReason.ENUM_UNKNOWN, (TeamPrompts.RISK.schema.validate(stance) as Validation.Invalid).reason)
        assertTrue(TeamPrompts.STOCK.schema.validate(stance) is Validation.Valid)
    }
}
