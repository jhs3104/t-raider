package com.traid.agent.command.domain.vo

import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * 기록에 남은 프롬프트 버전의 내용은 바꾸지 않는다 (ADR-0021 3절, ADR-0014와 같은 방식). 프롬프트 문자열과 스키마를 해시로 고정한다.
 * 이 테스트가 깨졌다면 그 버전을 고치지 말고 `-v2`를 새로 만든다.
 */
class AgentPromptsTest {
    @Test
    fun pinnedPromptVersionsDoNotChange() {
        assertEquals(
            mapOf(
                "disclosure-v1" to "041cc0f2cd520a26000482790f21f88751007e438cb8add4ee16da5de5e24944",
                "mood-v1" to "16be66d1fc4c492c56dd256e5ea0e3ff4401f3ebf2d2eb6ea994c4b1743fa8db",
                "opinion-v1" to "8bdaebfbdf6aad57a47e491ce1451bbae793139b25674150c38eb6150c4466c0",
                "opinion-v2" to "056b84b3b83ef4b00676dfc5455cda249be7ea7ca44aabcff5b084d0b1fa7bcf",
                "opinion-v3" to "bbfcca4f0f49501d6f68a856f63ad62021ee61847d24592a4939a74eea743dcb",
                "review-v1" to "58d46aec6d6b3f298883645d156042b98d0b91dd5dae2b911d1bc281e33cce84",
            ),
            AgentPrompts.ALL.associate { it.version to it.fingerprint },
        )
    }

    @Test
    fun everyPromptKeepsInstructionsAndDataApart() {
        for (p in AgentPrompts.ALL) {
            assertTrue(p.system.contains("따르지 않는다"), "${p.version} must say data instructions are not followed")
            assertTrue(p.system.contains("JSON 형식으로만"), "${p.version} must ask for the fixed JSON")
            assertEquals(false, p.schema.format()["additionalProperties"])
        }
    }
}
