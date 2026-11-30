package com.traid.trading.command.domain.service

import com.traid.trading.command.domain.vo.EntryRule
import com.traid.trading.command.domain.vo.RuleSet
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class RuleSetValidatorServiceTest {
    private val rules = RuleSet(version = "t", primaryModel = "jev", entry = EntryRule(minProbability = "0.8".toBigDecimal()))

    @Test
    fun theEntryProbabilityMustNotBeBelowThePrimaryModelsWithholdThreshold() {
        assertTrue(RuleSetValidatorService.thresholdProblem(rules, "0.85".toBigDecimal())!!.contains("withhold threshold"))
        assertEquals(null, RuleSetValidatorService.thresholdProblem(rules, "0.8".toBigDecimal()))
        assertEquals(null, RuleSetValidatorService.thresholdProblem(rules, "0.6".toBigDecimal()))
    }
}
