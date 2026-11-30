package com.traid.agent.command.domain.vo

import com.traid.agent.command.domain.service.CanonicalJson
import com.traid.common.Market
import com.traid.common.Symbol
import org.junit.jupiter.api.Test
import java.lang.reflect.Modifier
import java.lang.reflect.ParameterizedType
import java.math.BigDecimal
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.util.UUID
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * 의견의 입력에는 자유 글이 없다 (ADR-0021 4절). 한 에이전트가 쓴 글(근거)이나 기사 글이 의견 프롬프트로 들어가면
 * 기사 속의 지시가 사슬을 타고 퍼진다. 이 테스트가 입력 형을 고정한다.
 */
class OpinionInputSnapshotTest {
    /** 문자열 필드는 이 이름만 허용한다: 종목 코드, 종목 이름(상장 종목 표), 판정 모델 ID. */
    private val allowedStringFields = setOf("symbol", "name", "modelId")

    private val allowedLeafTypes =
        setOf(
            Int::class.javaPrimitiveType,
            Int::class.javaObjectType,
            Double::class.javaPrimitiveType,
            Double::class.javaObjectType,
            Boolean::class.javaPrimitiveType,
            Boolean::class.javaObjectType,
            BigDecimal::class.java,
            Instant::class.java,
            LocalDate::class.java,
            UUID::class.java,
            Market::class.java,
        )

    private fun walk(
        type: Class<*>,
        path: String,
        seen: MutableSet<Class<*>>,
        problems: MutableList<String>,
    ) {
        if (!seen.add(type)) return
        for (f in type.declaredFields.filter { !Modifier.isStatic(it.modifiers) }) {
            val name = "$path.${f.name}"
            if (f.name.contains("reason", ignoreCase = true)) problems += "$name looks like free text"
            val t = f.type
            when {
                t == String::class.java -> if (f.name !in allowedStringFields) problems += "$name is a free-text String"
                t.isEnum -> Unit
                t in allowedLeafTypes -> Unit
                List::class.java.isAssignableFrom(t) -> {
                    val arg = (f.genericType as ParameterizedType).actualTypeArguments.single()
                    val element = (arg as? Class<*>) ?: (arg as java.lang.reflect.WildcardType).upperBounds.single() as Class<*>
                    if (element == String::class.java) problems += "$name is a list of free text" else walk(element, name, seen, problems)
                }
                t.name.startsWith("com.traid.agent.") -> walk(t, name, seen, problems)
                else -> problems += "$name has an unchecked type ${t.name}"
            }
        }
    }

    @Test
    fun theOpinionInputTypeHasNoFreeTextFields() {
        val problems = mutableListOf<String>()
        walk(OpinionInputSnapshot::class.java, "snapshot", mutableSetOf(), problems)
        assertEquals(emptyList(), problems)
    }

    private val asOf = Instant.parse("2026-11-25T01:12:00Z")
    private val trigger = UUID.randomUUID()
    private val disclosureCluster = UUID.randomUUID()

    private fun snapshot(): OpinionInputSnapshot =
        OpinionInputSnapshot(
            symbol = Symbol("005930"),
            market = Market.KR,
            name = "삼성전자",
            asOf = asOf,
            holding = HoldingFacts(true, 2, -1.2, HoldingExitPolicy.FIXED),
            events =
                listOf(
                    EventFacts(
                        trigger,
                        EventKind.NEWS,
                        EventRole.TRIGGER,
                        asOf.minus(Duration.ofMinutes(30)),
                        3,
                        judgment = JudgmentFacts(UUID.randomUUID(), JudgmentDirection.POSITIVE, 0.86, false, "jev"),
                    ),
                    EventFacts(
                        disclosureCluster,
                        EventKind.DISCLOSURE,
                        EventRole.RECENT,
                        asOf.minus(Duration.ofHours(5)),
                        1,
                        disclosure =
                            DisclosureFacts(
                                UUID.randomUUID(),
                                Impact.POSITIVE,
                                0.81,
                                DisclosureCategory.CONTRACT,
                                Materiality.HIGH,
                                false,
                            ),
                    ),
                    EventFacts(
                        UUID.randomUUID(),
                        EventKind.NEWS,
                        EventRole.PENDING,
                        asOf.minus(Duration.ofMinutes(10)),
                        1,
                        judgment = JudgmentFacts(UUID.randomUUID(), JudgmentDirection.NEGATIVE, 0.55, true, "jev"),
                    ),
                ),
            recentJudgments5d = JudgmentCounts(3, 1, 2, 1),
            chart =
                ChartFacts(
                    LocalDate.parse("2026-11-24"),
                    61200.0,
                    2.1,
                    3.4,
                    6.0,
                    2.2,
                    1.7,
                    LevelFacts(-1.2, 3),
                    LevelFacts(0.4, 2),
                    TrendFacts(TrendDirection.FALLING, true),
                ),
            mood = MoodFacts(UUID.randomUUID(), MoodState.NEUTRAL, 0.62, LocalDate.parse("2026-11-25")),
        )

    private fun keys(
        value: Any?,
        out: MutableList<String> = mutableListOf(),
    ): List<String> {
        when (value) {
            is Map<*, *> ->
                value.forEach { (k, v) ->
                    out += k.toString()
                    keys(v, out)
                }
            is List<*> -> value.forEach { keys(it, out) }
        }
        return out
    }

    @Test
    fun theSerializedInputHasTheAdrShapeAndNoReasonKey() {
        val map = snapshot().toMap()
        val all = keys(map)
        assertFalse(all.any { it.contains("reason", ignoreCase = true) }, "serialized input must not carry reasons: $all")
        assertEquals(
            setOf("symbol", "market", "name", "asOf", "holding", "events", "recentJudgments5d", "chart", "mood"),
            map.keys,
        )
        val events = map["events"] as List<*>
        val first = events[0] as Map<*, *>
        assertEquals("news", first["kind"])
        assertEquals("trigger", first["role"])
        assertEquals(mapOf("direction" to "positive", "probability" to 0.86, "modelId" to "jev"), first["judgment"])
        // 공시 묶음은 공시 판정만 싣는다
        val second = events[1] as Map<*, *>
        assertFalse("judgment" in second)
        assertEquals("contract", (second["disclosure"] as Map<*, *>)["category"])
        // 판단 보류인 판정은 방향을 싣지 않는다
        assertEquals(mapOf("withheld" to true, "modelId" to "jev"), (events[2] as Map<*, *>)["judgment"])
        // 판정과 메시지의 ID는 프롬프트에 싣지 않고 입력 링크로만 남긴다
        assertFalse(CanonicalJson.write(map).contains(snapshot().mood!!.messageId.toString()))
        // 보유하지 않았으면 held만
        assertEquals(mapOf("held" to false), HoldingFacts(false).toMap())
    }

    @Test
    fun theOpinionMessageConsumesItsClustersAndLinksItsInputs() {
        val s = snapshot()
        val pending = s.events[2].clusterId
        val m =
            TradeOpinion.message(
                UUID.randomUUID(),
                TradeOpinion(OpinionAction.BUY, BigDecimal("0.83"), listOf("news"), listOf("근거")),
                "ollama:qwen3:30b",
                s,
                trigger,
                listOf(pending),
                asOf.minus(Duration.ofMinutes(30)),
                BigDecimal("0.6"),
                Duration.ofHours(6),
                1200,
                asOf,
            )
        val triggerLinks =
            m.inputs
                .filter { it.kind == InputKind.TRIGGER_CLUSTER }
                .map { it.ref }
                .toSet()
        assertEquals(setOf(trigger.toString(), pending.toString()), triggerLinks)
        assertTrue(m.inputs.contains(AgentMessageInput.of(InputKind.CLUSTER, disclosureCluster)))
        assertEquals(2, m.inputs.count { it.kind == InputKind.JUDGMENT })
        assertEquals(2, m.inputs.count { it.kind == InputKind.MESSAGE }) // 공시 판정, 분위기
        assertFalse(m.withheld)
        assertFalse(m.late)
        assertEquals("buy", m.label)
        assertEquals(64, m.inputHash.length)
        // 근거는 출력(payload)에만 있고 입력에는 없다
        assertEquals(listOf("근거"), m.payload["reasons"])
        assertFalse(CanonicalJson.write(m.inputSnapshot).contains("근거"))
    }

    @Test
    fun anOpinionWithoutItsTriggerLinkIsRejected() {
        val s = snapshot()
        val m =
            TradeOpinion.message(
                UUID.randomUUID(),
                TradeOpinion(OpinionAction.HOLD, BigDecimal("0.5"), listOf("news"), emptyList()),
                "ollama:x",
                s,
                trigger,
                emptyList(),
                asOf,
                BigDecimal("0.6"),
                Duration.ofHours(6),
                null,
                asOf,
            )
        assertTrue(m.withheld)
        assertFailsWith<IllegalArgumentException> { m.copy(inputs = m.inputs.filter { it.kind != InputKind.TRIGGER_CLUSTER }) }
        assertFailsWith<IllegalArgumentException> { m.copy(inputs = emptyList()) }
    }
}
