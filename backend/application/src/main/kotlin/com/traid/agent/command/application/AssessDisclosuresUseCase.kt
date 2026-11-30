package com.traid.agent.command.application

import com.traid.agent.command.domain.entity.AgentMessage
import com.traid.agent.command.domain.repository.AgentMessageRepository
import com.traid.agent.command.domain.repository.AgentRejectionRepository
import com.traid.agent.command.domain.vo.AgentKind
import com.traid.agent.command.domain.vo.AgentPrompts
import com.traid.agent.command.domain.vo.DisclosureAssessment
import com.traid.agent.command.domain.vo.FollowUpDisclosure
import com.traid.agent.command.domain.vo.RejectionReason
import com.traid.common.CanonicalJson
import com.traid.common.Symbol
import com.traid.common.sha256Hex
import com.traid.news.query.ArticleQuery
import com.traid.news.query.ArticleView
import com.traid.news.query.ClusterKindView
import com.traid.news.query.EventClusterQuery
import com.traid.news.query.EventClusterView
import com.traid.news.query.SourceTypeView
import org.slf4j.LoggerFactory
import java.time.Clock
import java.util.UUID

data class DisclosureReport(
    val candidates: Int,
    val saved: Int,
    val rejected: Int,
    val skippedDisabled: Boolean = false,
)

/** ADR-0021 2·5절. 공시 묶음을 연 첫 기사(NEW)마다 로컬 LLM을 한 번 부른다. 공시 원문은 받지 않고 목록 정보만 쓴다. 지시와 데이터는 나눈다. */
class AssessDisclosuresUseCase(
    private val llm: AgentLlm,
    private val clusters: EventClusterQuery,
    private val articles: ArticleQuery,
    private val names: () -> Map<Symbol, String>,
    private val messages: AgentMessageRepository,
    private val rejections: AgentRejectionRepository,
    private val settings: AgentSettings,
    private val clock: Clock,
    private val onSaved: () -> Unit = {},
) {
    private val log = LoggerFactory.getLogger(AssessDisclosuresUseCase::class.java)
    private val caller = AgentCaller(llm, rejections, clock)
    private val prompt = AgentPrompts.DISCLOSURE

    fun assessPending(): DisclosureReport {
        if (!llm.enabled) return DisclosureReport(0, 0, 0, skippedDisabled = true)
        val now = clock.instant()
        val opened =
            clusters
                .openedSince(now.minus(settings.disclosureLookback), ClusterKindView.DISCLOSURE, marketWide = false)
                .filter { it.symbol != null && !it.firstBackfill && !PriorClusterRule.skipAsDisclosure(it) }
        if (opened.isEmpty()) return DisclosureReport(0, 0, 0)
        val done = messages.assessedArticles(opened.map { it.firstArticleId }, llm.modelId, prompt.version)
        val tried = rejections.attempts(AgentKind.DISCLOSURE, opened.map { it.firstArticleId.toString() })
        val pending =
            opened
                .filter { it.firstArticleId !in done && (tried[it.firstArticleId.toString()] ?: 0) < settings.disclosureMaxAttempts }
                .take(settings.disclosureMaxPerRun)
        if (pending.isEmpty()) return DisclosureReport(opened.size, 0, 0)
        val texts = articles.byIds(pending.map { it.firstArticleId }).associateBy { it.id }
        val nameMap = runCatching { names() }.getOrDefault(emptyMap())
        var saved = 0
        var rejected = 0
        for (c in pending) {
            val article = texts[c.firstArticleId] ?: continue
            when (assess(c, article, nameMap, AgentWork.DISCLOSURE)) {
                is Assessed.Saved -> saved++
                Assessed.Failed -> rejected++
                Assessed.AlreadyThere -> Unit
            }
        }
        if (saved > 0) runCatching { onSaved() }
        return DisclosureReport(opened.size, saved, rejected)
    }

    /** ADR-0022 2절. 그림자 단계에서는 공시 판정 메시지로 저장하지 않는다. 저장하면 엔진이 쓰는 한 번짜리 의견의 입력이 그림자 때문에 바뀐다. */
    fun assessForFollowUp(
        cluster: EventClusterView,
        work: AgentWork,
        triggerRef: String,
    ): FollowUpDisclosure? {
        val symbol = cluster.symbol ?: return null
        if (!llm.enabled || cluster.kind != ClusterKindView.DISCLOSURE) return null
        val article = articles.byIds(listOf(cluster.firstArticleId)).firstOrNull() ?: return null
        val user = userData(symbol, article, runCatching { names() }.getOrDefault(emptyMap()))
        val hash = sha256Hex(CanonicalJson.write(user))
        val r =
            caller.call(AgentKind.DISCLOSURE, prompt, work, user, cluster.market, symbol, triggerRef, hash) as? AgentCall.Ok ?: return null
        val d = DisclosureAssessment.from(r.valid)
        val withheld = AgentMessage.withheld(AgentMessage.scaled(d.probability), settings.disclosureThreshold)
        return FollowUpDisclosure(
            cluster.firstArticleId,
            if (withheld) null else d.impact,
            if (withheld) null else d.probability.toDouble(),
            d.category,
            d.materiality,
            withheld,
        )
    }

    private fun userData(
        symbol: Symbol,
        article: ArticleView,
        nameMap: Map<Symbol, String>,
    ): Map<String, Any?> {
        val name = nameMap[symbol]?.trim()
        return mapOf(
            "source" to if (article.sourceType == SourceTypeView.EDGAR) "EDGAR" else "DART",
            "title" to article.title,
            "summary" to article.summary,
            "publisher" to article.publisher,
            "published_at" to article.publishedAt.toString(),
            "target" to if (name.isNullOrEmpty() || name == symbol.value) symbol.value else "$name(${symbol.value})",
        )
    }

    private sealed interface Assessed {
        data class Saved(
            val message: AgentMessage,
        ) : Assessed

        data object AlreadyThere : Assessed

        data object Failed : Assessed
    }

    private fun assess(
        c: EventClusterView,
        article: ArticleView,
        nameMap: Map<Symbol, String>,
        work: AgentWork,
    ): Assessed {
        val symbol = c.symbol!!
        val user = userData(symbol, article, nameMap)
        val hash = sha256Hex(CanonicalJson.write(user))
        return when (
            val r =
                caller.call(AgentKind.DISCLOSURE, prompt, work, user, c.market, symbol, c.firstArticleId.toString(), hash)
        ) {
            is AgentCall.Rejected -> Assessed.Failed
            is AgentCall.Ok -> {
                val message =
                    DisclosureAssessment.message(
                        UUID.randomUUID(),
                        DisclosureAssessment.from(r.valid),
                        llm.modelId,
                        c.market,
                        symbol,
                        c.firstArticleId,
                        c.id,
                        c.firstPublishedAt,
                        settings.disclosureThreshold,
                        settings.trigger.lateAfter,
                        user,
                        r.latencyMs,
                        clock.instant(),
                    )
                try {
                    if (messages.insert(message)) Assessed.Saved(message) else Assessed.AlreadyThere
                } catch (e: Exception) {
                    log.warn("disclosure assessment not saved for article {}: {}", c.firstArticleId, e.javaClass.simpleName)
                    caller.reject(
                        AgentKind.DISCLOSURE,
                        prompt,
                        c.market,
                        symbol,
                        c.firstArticleId.toString(),
                        hash,
                        RejectionReason.SAVE_FAILED,
                        null,
                    )
                    Assessed.Failed
                }
            }
        }
    }
}
