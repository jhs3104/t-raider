package com.traid.news.command.domain

import com.traid.common.Market
import java.time.Instant
import java.time.temporal.ChronoUnit
import java.util.UUID

/** 같은 기사인지 가르는 값. 시장, 정규화한 제목, 초 단위로 자른 발행 시각. */
data class SameArticleKey(
    val market: Market?,
    val title: String,
    val publishedAt: Instant,
)

/** 이미 저장된 같은 기사의 후보 한 줄. 저장소가 키로 찾아 돌려주고, 붙일 기사는 [SameArticle.pickStored]가 고른다. */
data class StoredSameArticle(
    val id: UUID,
    val key: SameArticleKey,
    val collectedAt: Instant,
)

/** 같은 기사 묶음을 합친 결과. 저장할 기사 줄 하나와 대표가 아닌 사본들의 다른 출처. */
data class MergedArticle(
    val article: Article,
    val aliases: List<ArticleAlias>,
)

/**
 * 다른 출처에서 온 같은 기사(ADR-0025).
 * 같은 기사: 뉴스이고(공시는 합치지 않는다), 시장이 같고, 제목이 같고(앞뒤 공백을 자르고 연속 공백을 하나로 본 뒤 완전히 같음),
 * 발행 시각이 초 단위까지 같다. 비슷한 제목은 합치지 않는다(사건 묶음의 일이다).
 */
object SameArticle {
    private val WHITESPACE = Regex("\\s+")

    fun normalizeTitle(title: String): String = title.trim().replace(WHITESPACE, " ")

    /** 공시는 합치지 않으므로 null. */
    fun keyOf(a: Article): SameArticleKey? = keyOf(a.kind, a.market, a.title, a.publishedAt)

    fun keyOf(
        kind: ArticleKind,
        market: Market?,
        title: String,
        publishedAt: Instant,
    ): SameArticleKey? =
        if (kind != ArticleKind.NEWS) null else SameArticleKey(market, normalizeTitle(title), publishedAt.truncatedTo(ChronoUnit.SECONDS))

    /** 들어온 순서(출처 목록 순서)를 지키며 같은 기사끼리 묶는다. 공시는 하나씩 따로다. */
    fun group(articles: List<Article>): List<List<Article>> {
        val groups = LinkedHashMap<Any, MutableList<Article>>()
        articles.forEachIndexed { i, a -> groups.getOrPut(keyOf(a) ?: Single(i)) { mutableListOf() } += a }
        return groups.values.toList()
    }

    /**
     * 한 묶음을 한 줄로 합친다. copies는 출처 목록 순서다.
     * 대표: 수집 대상 우선순위가 높은 것, 같으면 종목 코드가 있는 것, 같으면 앞의 것. 제목·출처·외부 키·발행 시각은 대표의 것이다.
     * 종목 코드는 묶음 전체의 합집합이고, 링크·요약·발행사는 대표에 없으면 묶음에서 처음으로 값이 있는 것을 쓴다.
     */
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

    /**
     * 키마다 늦게 온 사본을 붙일 저장된 기사. 먼저 수집한 것, 같으면 ID 순.
     * 이미 저장된 사본(ADR-0025 결정 5)이 여럿 있어도 하나로 정해진다.
     */
    fun pickStored(candidates: Collection<StoredSameArticle>): Map<SameArticleKey, UUID> =
        candidates
            .groupBy { it.key }
            .mapValues { (_, rows) -> rows.minWith(compareBy<StoredSameArticle>({ it.collectedAt }, { it.id })).id }

    /**
     * 다른 실행에서 늦게 온 사본(ADR-0025 결정 3). 저장된 기사 줄은 바꾸지 않고(판정 입력을 바꾸지 않는다)
     * 사본마다 다른 출처 하나를 만든다. 사본이 가져온 종목 코드·요약·발행사는 버린다.
     */
    fun attachLate(
        storedId: UUID,
        copies: List<Article>,
    ): List<ArticleAlias> = copies.map { ArticleAlias(it.externalKey, it.sourceType, it.url, storedId, it.collectedAt) }

    private data class Single(
        val index: Int,
    )
}
