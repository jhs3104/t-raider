package com.traid.evaluation.command.application

import com.traid.common.Market
import com.traid.common.Symbol
import com.traid.common.zone
import com.traid.evaluation.command.domain.entity.ArticleLabel
import com.traid.evaluation.command.domain.repository.ArticleLabelRepository
import com.traid.evaluation.command.domain.service.ModelScoringService
import com.traid.evaluation.command.domain.vo.LabelTarget
import com.traid.evaluation.command.domain.vo.LabelValue
import com.traid.evaluation.command.domain.vo.LabeledCase
import com.traid.evaluation.command.domain.vo.ModelAnswer
import com.traid.evaluation.command.domain.vo.ModelScore
import com.traid.evaluation.command.domain.vo.ModelVerdict
import com.traid.evaluation.query.CalibrationBucketView
import com.traid.evaluation.query.ClassScoreView
import com.traid.evaluation.query.LabelEntryView
import com.traid.evaluation.query.LabelQueueItemView
import com.traid.evaluation.query.LabelTargetView
import com.traid.evaluation.query.LabelValueView
import com.traid.evaluation.query.MarketScoreView
import com.traid.evaluation.query.ModelCheckGateQuery
import com.traid.evaluation.query.ModelCheckGateView
import com.traid.evaluation.query.ModelCheckReportView
import com.traid.evaluation.query.ModelScoreView
import com.traid.judgment.query.JudgmentQuery
import com.traid.judgment.query.JudgmentView
import com.traid.judgment.query.VerdictView
import com.traid.market.query.ListedStockQuery
import com.traid.news.query.ArticleQuery
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.util.UUID

/** 잘못된 정답 표시 요청(없는 기사, 판정이 없는 대상 등). 메시지는 화면에 그대로 보여 줘도 된다. */
class InvalidLabelException(
    message: String,
) : RuntimeException(message)

/**
 * 판정 모델 확인 관문(ADR-0019): 사람이 기사마다 정답을 정하고, 모델 판정을 그 정답에 맞대어 본다.
 * 대기열은 모델의 답을 싣지 않는다.
 */
class ModelCheckService(
    private val labels: ArticleLabelRepository,
    private val judgments: JudgmentQuery,
    private val articles: ArticleQuery,
    private val listed: ListedStockQuery,
    private val targetPerMarket: Int,
    private val clock: Clock,
    private val queueWindow: Duration = Duration.ofDays(QUEUE_DAYS),
) : ModelCheckGateQuery {
    /**
     * 아직 정답이 없는 (기사, 대상)을 limit개. 소급이 아닌 판정이 하나라도 있는 쌍만 후보다.
     * 발행일(서울 기준)이 최근인 날부터, 같은 날 안에서는 쌍마다 고정된 해시 순서로 섞고, 국내와 미국을 번갈아 낸다.
     * 같은 상태에서 부르면 같은 순서가 나온다.
     */
    fun nextToLabel(
        market: Market?,
        limit: Int,
    ): List<LabelQueueItemView> {
        require(limit in 1..MAX_LIMIT) { "limit out of range" }
        val now = clock.instant()
        val candidates =
            judgments
                .all(now - queueWindow, now.plusSeconds(1))
                .filter { !it.backfill && (market == null || it.targetMarket == market) }
                .groupBy { Triple(it.articleId, it.targetSymbol, it.targetMarket) }
                .map { (k, v) -> Candidate(k.first, k.second, k.third, v.minOf { it.publishedAt }) }
        if (candidates.isEmpty()) return emptyList()
        val done = labels.labeledPairs(candidates.map { it.articleId }.toSet())
        val open = candidates.filter { (it.articleId to LabelTarget(it.symbol, it.market)) !in done }
        val perMarket =
            Market.entries.associateWith { m ->
                open.filter { it.market == m }.sortedWith(
                    compareByDescending<Candidate> { it.day() }.thenBy { it.hash() }.thenBy { it.articleId },
                )
            }
        val ordered = interleave(perMarket[Market.KR].orEmpty(), perMarket[Market.US].orEmpty())
        // 기사가 지워졌을 수도 있으니 여유를 두고 읽는다.
        val head = ordered.take(limit * 2)
        val byId = articles.byIds(head.map { it.articleId }.toSet()).associateBy { it.id }
        val names = listed.names()
        return head
            .mapNotNull { c ->
                val a = byId[c.articleId] ?: return@mapNotNull null
                LabelQueueItemView(a.id, targetView(c.symbol, c.market, names), a.title, a.summary, a.publisher, a.publishedAt, a.url)
            }.take(limit)
    }

    /** 정답을 붙이거나 고친다. 그 기사에 소급이 아닌 판정이 있는 대상만 받는다. */
    fun label(
        articleId: UUID,
        symbol: String?,
        market: Market,
        value: LabelValueView,
        note: String?,
    ): LabelEntryView {
        val target = LabelTarget(parseSymbol(symbol), market)
        if (note != null &&
            note.trim().length > ArticleLabel.NOTE_MAX
        ) {
            throw InvalidLabelException("메모는 ${ArticleLabel.NOTE_MAX}자까지 쓸 수 있습니다")
        }
        val article = articles.byIds(listOf(articleId)).firstOrNull() ?: throw InvalidLabelException("기사를 찾지 못했습니다")
        val judged = judgments.forArticles(listOf(articleId))[articleId].orEmpty().any { !it.backfill && it.matches(target) }
        if (!judged) throw InvalidLabelException("이 기사에는 그 대상으로 한 판정이 없습니다")
        val now = clock.instant()
        val existing = labels.find(articleId, target)
        val saved =
            if (existing == null) {
                ArticleLabel(articleId, target, value.toDomain(), now, note)
            } else {
                existing.also { it.relabel(value.toDomain(), now, note) }
            }
        labels.save(saved)
        return saved.toView(article.title, article.url, listed.names())
    }

    /** 지웠으면 true. */
    fun unlabel(
        articleId: UUID,
        symbol: String?,
        market: Market,
    ): Boolean = labels.delete(articleId, LabelTarget(parseSymbol(symbol), market))

    /** 최근에 표시한 정답, 최신 먼저. */
    fun recentLabels(limit: Int): List<LabelEntryView> {
        require(limit in 1..MAX_LIMIT) { "limit out of range" }
        val rows = labels.recent(limit)
        val byId = articles.byIds(rows.map { it.articleId }.toSet()).associateBy { it.id }
        val names = listed.names()
        return rows.map { l -> l.toView(byId[l.articleId]?.title, byId[l.articleId]?.url, names) }
    }

    /** 정답이 붙은 쌍마다, 모델별로 가장 이른 소급이 아닌 판정을 정답과 맞댄다. */
    fun report(): ModelCheckReportView {
        val all = labels.all()
        val byArticle = judgments.forArticles(all.map { it.articleId }.toSet())
        val cases =
            all.map { l ->
                val answers =
                    byArticle[l.articleId]
                        .orEmpty()
                        .filter { !it.backfill && it.matches(l.target) }
                        .map { it.toAnswer() }
                LabeledCase(l.label, l.target.market, answers)
            }
        return ModelCheckReportView(all.size, LabelValue.entries.map { it.toView() }, ModelScoringService.score(cases).map { it.toView() })
    }

    override fun status(): ModelCheckGateView {
        val counts = labels.countByMarket()
        val kr = counts[Market.KR] ?: 0
        val us = counts[Market.US] ?: 0
        return ModelCheckGateView(kr, us, targetPerMarket, kr >= targetPerMarket && us >= targetPerMarket)
    }

    private data class Candidate(
        val articleId: UUID,
        val symbol: Symbol?,
        val market: Market,
        val publishedAt: Instant,
    ) {
        fun day(): LocalDate = publishedAt.atZone(Market.KR.zone()).toLocalDate()

        /** 쌍과 날짜로만 정해지는 값. 실행마다 같다. */
        fun hash(): Int = "$articleId|${symbol?.value.orEmpty()}|${day()}".hashCode()
    }

    private fun <T> interleave(
        a: List<T>,
        b: List<T>,
    ): List<T> {
        val out = ArrayList<T>(a.size + b.size)
        for (i in 0 until maxOf(a.size, b.size)) {
            a.getOrNull(i)?.let(out::add)
            b.getOrNull(i)?.let(out::add)
        }
        return out
    }

    private fun parseSymbol(symbol: String?): Symbol? =
        symbol?.let {
            try {
                Symbol(it)
            } catch (_: IllegalArgumentException) {
                throw InvalidLabelException("종목 코드가 올바르지 않습니다")
            }
        }

    private fun JudgmentView.matches(target: LabelTarget) = targetSymbol == target.symbol && targetMarket == target.market

    private fun JudgmentView.toAnswer() =
        ModelAnswer(modelId, promptVersion, verdict.toDomain(), probability.toDouble(), withheld, judgedAt)

    private fun targetView(
        symbol: Symbol?,
        market: Market,
        names: Map<Symbol, String>,
    ) = LabelTargetView(
        symbol?.value,
        symbol?.let { names[it] ?: it.value } ?: if (market == Market.KR) "국내 시장 전체" else "미국 시장 전체",
        market,
    )

    private fun ArticleLabel.toView(
        title: String?,
        url: String?,
        names: Map<Symbol, String>,
    ) = LabelEntryView(articleId, targetView(target.symbol, target.market, names), label.toView(), labeledAt, note, revision, title, url)

    companion object {
        const val QUEUE_DAYS = 14L
        const val MAX_LIMIT = 200
    }
}

private fun LabelValueView.toDomain() = LabelValue.valueOf(name)

private fun LabelValue.toView() = LabelValueView.valueOf(name)

private fun VerdictView.toDomain() = ModelVerdict.valueOf(name)

private fun ModelScore.toView() =
    ModelScoreView(
        modelId,
        promptVersion,
        nLabeled,
        nJudged,
        nWithheld,
        withheldRate,
        nScored,
        correct,
        accuracy,
        confusion,
        classes.map { ClassScoreView(it.label.toView(), it.precision, it.recall, it.support) },
        calibration.map { CalibrationBucketView(it.key, it.n, it.correct, it.accuracy) },
        byMarket.map { MarketScoreView(it.market, it.nLabeled, it.nJudged, it.nWithheld, it.nScored, it.accuracy) },
    )
