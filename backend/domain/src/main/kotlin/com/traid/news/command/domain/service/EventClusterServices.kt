package com.traid.news.command.domain.service

import com.traid.common.Market
import com.traid.common.Symbol
import com.traid.news.command.domain.entity.EventCluster
import com.traid.news.command.domain.vo.ArticleKind
import com.traid.news.command.domain.vo.ClusterArticle
import com.traid.news.command.domain.vo.ClusterAssignment
import com.traid.news.command.domain.vo.ClusterRole
import com.traid.news.command.domain.vo.ClusterTarget
import com.traid.news.command.domain.vo.EventClusterMember
import com.traid.news.command.domain.vo.OpenCluster
import com.traid.news.command.domain.vo.SourceType
import java.text.Normalizer
import java.time.Duration
import java.time.Instant
import java.util.UUID

/** 제목 정규화(ADR-0021 6절). cluster-v2는 이 결과를 임베딩한다(ADR-0030 2절). */
object TitleNormalizerService {
    private val BRACKETED = Regex("\\[[^\\]]*]|<[^>]*>|【[^】]*】|〈[^〉]*〉|《[^》]*》")
    private val EDITION = Regex("\\((?:종합\\s*\\d*\\s*보?|\\d+\\s*보|속보|상보)\\)")
    private val PUNCTUATION = Regex("[\\p{P}\\p{S}]+")
    private val SPACES = Regex("\\s+")

    fun normalize(
        title: String,
        removeWords: Collection<String> = emptyList(),
    ): String {
        var t = Normalizer.normalize(title, Normalizer.Form.NFKC).lowercase()
        t = BRACKETED.replace(t, " ")
        t = EDITION.replace(t, " ")
        for (w in removeWords.map { Normalizer.normalize(it, Normalizer.Form.NFKC).lowercase().trim() }.filter { it.isNotEmpty() }) {
            t = t.replace(w, " ")
        }
        t = PUNCTUATION.replace(t, " ")
        return SPACES.replace(t, " ").trim()
    }
}

/** 공시의 정해진 키(ADR-0021 6절 5번). DART는 report_nm에서 [기재정정] 같은 말머리를 뗀 값, EDGAR는 제목의 [티커] 뒤 form 설명이다. */
object DisclosureKeyService {
    private val LEADING_TAGS = Regex("^(\\s*\\[[^\\]]*]\\s*)+")
    private val LEADING_TICKER = Regex("^\\s*\\[[^\\]]*]\\s*")
    private val SPACES = Regex("\\s+")

    val DART_WINDOW: Duration = Duration.ofDays(30)
    val EDGAR_WINDOW: Duration = Duration.ofDays(3)

    fun of(a: ClusterArticle): String? =
        when (a.sourceType) {
            SourceType.DART -> clean(LEADING_TAGS.replace(a.summary, ""))
            SourceType.EDGAR -> clean(LEADING_TICKER.replace(a.title, ""))
            else -> null
        }

    fun window(sourceType: SourceType): Duration? =
        when (sourceType) {
            SourceType.DART -> DART_WINDOW
            SourceType.EDGAR -> EDGAR_WINDOW
            else -> null
        }

    private fun clean(s: String): String? =
        SPACES.replace(Normalizer.normalize(s, Normalizer.Form.NFKC), " ").trim().lowercase().ifEmpty {
            null
        }
}

/** 사건 묶기의 대상, 열린 기간, 공시의 정해진 키로 묶기(ADR-0021 6절). 뉴스를 묶는 규칙은 EmbeddingClusterPolicyService(ADR-0030, 0031)다. */
object ClusterArticlesPolicyService {
    const val RECENT_MEMBERS = 20
    val STOCK_OPEN_WINDOW: Duration = Duration.ofHours(48)
    val MARKET_WIDE_OPEN_WINDOW: Duration = Duration.ofHours(12)

    fun openWindow(
        target: ClusterTarget,
        kind: ArticleKind,
    ): Duration =
        if (kind == ArticleKind.DISCLOSURE) {
            DisclosureKeyService.DART_WINDOW
        } else if (target.symbol == null) {
            MARKET_WIDE_OPEN_WINDOW
        } else {
            STOCK_OPEN_WINDOW
        }

    internal fun assignDisclosure(
        algorithmVersion: String,
        article: ClusterArticle,
        target: ClusterTarget,
        open: List<OpenCluster>,
        now: Instant,
        newId: () -> UUID,
    ): ClusterAssignment {
        val window = openWindow(target, article.kind)
        val best =
            open
                .filter {
                    it.cluster.kind == article.kind &&
                        it.cluster.target == target &&
                        !it.lastPublishedAt.isBefore(article.publishedAt.minus(window))
                }.mapNotNull { c -> matchedDisclosure(article, c)?.let { c to it } }
                .sortedWith(
                    compareBy<Pair<OpenCluster, UUID>> { it.first.cluster.firstPublishedAt }
                        .thenBy { it.first.cluster.createdAt }
                        .thenBy { it.first.cluster.id },
                ).firstOrNull()
        if (best != null) {
            val (c, matched) = best
            return ClusterAssignment(
                EventClusterMember(c.cluster.id, article.id, target, algorithmVersion, ClusterRole.REPEAT, 1.0, matched, now),
                null,
            )
        }
        val cluster = EventCluster(newId(), target, article.kind, article.id, article.publishedAt, algorithmVersion, now)
        return ClusterAssignment(
            EventClusterMember(cluster.id, article.id, target, algorithmVersion, ClusterRole.NEW, null, null, now),
            cluster,
        )
    }

    private fun matchedDisclosure(
        article: ClusterArticle,
        cluster: OpenCluster,
    ): UUID? {
        val key = DisclosureKeyService.of(article) ?: return null
        val window = DisclosureKeyService.window(article.sourceType) ?: return null
        return cluster.recentMembers
            .sortedByDescending { it.publishedAt }
            .take(RECENT_MEMBERS)
            .firstOrNull {
                it.sourceType == article.sourceType &&
                    DisclosureKeyService.of(it) == key &&
                    Duration.between(it.publishedAt, article.publishedAt).abs() <= window
            }?.id
    }

    fun targetsOf(
        symbols: Set<Symbol>,
        market: Market?,
    ): List<ClusterTarget> =
        if (symbols.isEmpty()) {
            listOf(ClusterTarget(market ?: Market.KR, null))
        } else {
            symbols.sortedBy { it.value }.map { ClusterTarget(market ?: Market.inferFrom(it.value), it) }
        }
}
