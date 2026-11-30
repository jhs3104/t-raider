package com.traid.agent.command.application

import com.traid.agent.command.domain.repository.AgentMessageRepository
import com.traid.agent.command.domain.repository.AgentRejectionRepository
import com.traid.agent.command.domain.service.CanonicalJson
import com.traid.agent.command.domain.vo.DisclosureCategory
import com.traid.agent.command.domain.vo.Impact
import com.traid.agent.command.domain.vo.Materiality
import com.traid.agent.command.domain.vo.RejectionReason
import com.traid.common.Market
import com.traid.common.Symbol
import com.traid.news.query.ArticleQuery
import com.traid.news.query.ArticleView
import com.traid.news.query.ClusterKindView
import com.traid.news.query.EventClusterQuery
import com.traid.news.query.EventClusterView
import com.traid.news.query.LanguageView
import com.traid.news.query.SourceTypeView
import com.traid.news.query.TargetPriorityView
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import org.junit.jupiter.api.Test
import java.math.BigDecimal
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import java.util.UUID
import kotlin.test.assertEquals
import kotlin.test.assertNull

/**
 * 되묻기 `DISCLOSURE_CHECK`는 1단계(그림자)에서 아무것도 저장하지 않는다(ADR-0022 1단계 구현 메모).
 * 공시 판정 메시지를 저장하면 엔진이 쓰는 한 번짜리 의견의 입력과 공시 판정의 다시 할 횟수가 바뀐다.
 */
class FollowUpDisclosureTest {
    private val now = Instant.parse("2026-11-25T01:30:00Z")
    private val trigger = UUID.randomUUID().toString()
    private val article = UUID.randomUUID()

    private val cluster =
        EventClusterView(
            UUID.randomUUID(),
            Market.KR,
            Symbol("005930"),
            ClusterKindView.DISCLOSURE,
            article,
            now,
            false,
            "cluster-v1",
            now,
            1,
        )

    private fun service(
        reply: Map<String, Any?>?,
        messages: AgentMessageRepository,
        rejections: AgentRejectionRepository,
    ): AssessDisclosuresService {
        val llm =
            object : AgentLlm {
                override val modelId = "ollama:test"
                override val enabled = true

                override fun chat(request: LlmRequest): LlmReply =
                    reply?.let { LlmReply.Answered(CanonicalJson.write(it), it, 900) } ?: LlmReply.Failed(RejectionReason.TIMEOUT, 0)
            }
        val articles = mockk<ArticleQuery>()
        every { articles.byIds(listOf(article)) } returns
            listOf(
                ArticleView(
                    article,
                    "[삼성전자] 단일판매ㆍ공급계약체결",
                    "단일판매ㆍ공급계약체결",
                    "https://example.com/d",
                    SourceTypeView.DART,
                    "삼성전자",
                    now,
                    setOf(Symbol("005930")),
                    Market.KR,
                    LanguageView.KO,
                    false,
                    TargetPriorityView.HOLDING,
                ),
            )
        return AssessDisclosuresService(
            llm,
            mockk<EventClusterQuery>(),
            articles,
            { emptyMap() },
            messages,
            rejections,
            AgentSettings(),
            Clock.fixed(now, ZoneOffset.UTC),
        )
    }

    @Test
    fun theFollowUpAssessmentIsReturnedButNeverSaved() {
        val messages = mockk<AgentMessageRepository>()
        val rejections = mockk<AgentRejectionRepository>(relaxed = true)
        val reply =
            mapOf(
                "impact" to "positive",
                "probability" to BigDecimal("0.8"),
                "category" to "contract",
                "materiality" to "high",
                "reasons" to listOf("r"),
            )
        val facts = service(reply, messages, rejections).assessForFollowUp(cluster, AgentWork.OPINION_OTHER, trigger)!!
        assertEquals(Impact.POSITIVE, facts.impact)
        assertEquals(DisclosureCategory.CONTRACT, facts.category)
        assertEquals(Materiality.HIGH, facts.materiality)
        assertEquals(article, facts.articleId)
        verify(exactly = 0) { messages.insert(any()) }
    }

    @Test
    fun aFailedFollowUpIsRecordedAgainstTheDeliberationNotTheArticle() {
        val messages = mockk<AgentMessageRepository>()
        val rejections = mockk<AgentRejectionRepository>(relaxed = true)
        assertNull(service(null, messages, rejections).assessForFollowUp(cluster, AgentWork.OPINION_OTHER, trigger))
        verify { rejections.record(match { it.triggerRef == trigger && it.promptVersion == "disclosure-v1" }) }
        verify(exactly = 0) { messages.insert(any()) }
    }
}
