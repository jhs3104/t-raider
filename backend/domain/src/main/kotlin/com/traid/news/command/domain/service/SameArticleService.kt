package com.traid.news.command.domain.service

import com.traid.common.Market
import com.traid.news.command.domain.entity.Article
import com.traid.news.command.domain.entity.ArticleAlias
import com.traid.news.command.domain.repository.StoredSameArticle
import com.traid.news.command.domain.vo.ArticleKind
import com.traid.news.command.domain.vo.MergedArticle
import com.traid.news.command.domain.vo.SameArticleKey
import java.time.Instant
import java.time.temporal.ChronoUnit
import java.util.UUID

/** 다른 출처에서 온 같은 기사(ADR-0025). 공시와 비슷한 제목은 합치지 않는다. */
object SameArticleService {
    private val WHITESPACE = Regex("\\s+")

    fun normalizeTitle(title: String): String = title.trim().replace(WHITESPACE, " ")

    fun keyOf(a: Article): SameArticleKey? = keyOf(a.kind, a.market, a.title, a.publishedAt)

    fun keyOf(
        kind: ArticleKind,
        market: Market?,
        title: String,
        publishedAt: Instant,
    ): SameArticleKey? =
        if (kind != ArticleKind.NEWS) null else SameArticleKey(market, normalizeTitle(title), publishedAt.truncatedTo(ChronoUnit.SECONDS))

    fun group(articles: List<Article>): List<List<Article>> {
        val groups = LinkedHashMap<Any, MutableList<Article>>()
        articles.forEachIndexed { i, a -> groups.getOrPut(keyOf(a) ?: Single(i)) { mutableListOf() } += a }
        return groups.values.toList()
    }

    fun merge(copies: List<Article>): MergedArticle {
        require(copies.isNotEmpty()) { "copies must not be empty" }
        val representative =
            copies
                .withIndex()
                .minWith(
                    compareBy<IndexedValue<Article>>({ it.value.targetPriority.ordinal }, { it.value.symbols.isEmpty() }, { it.index }),
                ).value
        val others = copies.filter { it !== representative }
        if (others.isEmpty()) return MergedArticle(representative, emptyList())
        val merged =
            representative.copy(
                symbols = representative.symbols + copies.flatMap { it.symbols },
                url = representative.url.ifBlank { copies.firstOrNull { it.url.isNotBlank() }?.url ?: representative.url },
                summary =
                    representative.summary.ifBlank {
                        copies.firstOrNull { it.summary.isNotBlank() }?.summary ?: representative.summary
                    },
                publisher =
                    representative.publisher?.takeIf { it.isNotBlank() }
                        ?: copies.firstNotNullOfOrNull { it.publisher?.takeIf(String::isNotBlank) },
            )
        val aliases = others.map { ArticleAlias(it.externalKey, it.sourceType, it.url, representative.id, it.collectedAt) }
        return MergedArticle(merged, aliases)
    }

    fun pickStored(candidates: Collection<StoredSameArticle>): Map<SameArticleKey, UUID> =
        candidates
            .groupBy { it.key }
            .mapValues { (_, rows) -> rows.minWith(compareBy<StoredSameArticle>({ it.collectedAt }, { it.id })).id }

    /** ADR-0025 결정 3. 저장된 기사 줄은 바꾸지 않는다(판정 입력을 바꾸지 않는다). */
    fun attachLate(
        storedId: UUID,
        copies: List<Article>,
    ): List<ArticleAlias> = copies.map { ArticleAlias(it.externalKey, it.sourceType, it.url, storedId, it.collectedAt) }

    private data class Single(
        val index: Int,
    )
}
