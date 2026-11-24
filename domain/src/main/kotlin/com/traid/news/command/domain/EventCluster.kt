package com.traid.news.command.domain

import com.traid.common.Market
import com.traid.common.Symbol
import java.text.Normalizer
import java.time.Duration
import java.time.Instant
import java.util.UUID

/** 사건 묶음 안에서의 역할 (ADR-0021 6절). 묶음을 연 (기사, 대상)은 [NEW], 이미 있던 묶음에 든 것은 [REPEAT](반복 기사)다. */
enum class ClusterRole { NEW, REPEAT }

/** 묶는 단위의 대상: 종목 하나 또는 시장 전체([symbol]이 null). 판정의 대상과 같다. */
data class ClusterTarget(
    val market: Market,
    val symbol: Symbol?,
)

/** 같은 대상의 같은 사건을 다룬 기사들. 넣기만 한다. 기사 수는 저장하지 않고 조회로 센다. */
data class EventCluster(
    val id: UUID,
    val target: ClusterTarget,
    val kind: ArticleKind,
    val firstArticleId: UUID,
    val firstPublishedAt: Instant,
    val algorithmVersion: String,
    val createdAt: Instant,
)

/** (기사, 대상)이 어느 묶음에 들었는지. [similarity]는 들어갈 때 견준 값이고 묶음을 연 기사는 null이다. */
data class EventClusterMember(
    val clusterId: UUID,
    val articleId: UUID,
    val target: ClusterTarget,
    val algorithmVersion: String,
    val role: ClusterRole,
    val similarity: Double?,
    val matchedArticleId: UUID?,
    val joinedAt: Instant,
)

/** 묶기에 쓰는 기사의 사실(제목, 요약, 링크, 출처, 발행 시각). 본문은 없다. */
data class ClusterArticle(
    val id: UUID,
    val sourceType: SourceType,
    val kind: ArticleKind,
    val language: Language,
    val title: String,
    val summary: String,
    val url: String,
    val publishedAt: Instant,
)

/** 열린 묶음과 그 최근 구성원(발행이 늦은 것부터 최대 [ClusterArticlesPolicy.RECENT_MEMBERS]개). */
data class OpenCluster(
    val cluster: EventCluster,
    val recentMembers: List<ClusterArticle>,
    /** 마지막 구성원의 발행 시각. */
    val lastPublishedAt: Instant,
)

/** 배정 결과. [cluster]는 새로 연 묶음일 때만 있다. */
data class ClusterAssignment(
    val member: EventClusterMember,
    val cluster: EventCluster?,
)

/**
 * 제목 정규화 (ADR-0021 6절, `cluster-v1`). NFKC → 소문자 → 대괄호·꺾쇠 안의 말머리 제거 → 판 표시((종합), (1보)) 제거 →
 * 그 대상의 종목 코드와 이름 제거 → 문장부호를 공백으로 → 공백 하나로.
 */
object TitleNormalizer {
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

/**
 * 제목 유사도 (ADR-0021 6절). 한국어는 공백을 뺀 정규화 제목의 글자 2-gram 집합의 Jaccard 계수, 영어는 불용어를 뺀 단어 집합의 Jaccard 계수.
 * 정규화 뒤 글자가 4자 미만이면 제목이 정확히 같을 때만 같다(1, 아니면 0).
 */
object TitleSimilarity {
    const val MIN_LENGTH = 4

    private val STOPWORDS =
        setOf(
            "a",
            "an",
            "the",
            "and",
            "or",
            "of",
            "to",
            "in",
            "on",
            "for",
            "at",
            "by",
            "with",
            "from",
            "as",
            "is",
            "are",
            "was",
            "were",
            "be",
            "been",
            "its",
            "it",
            "this",
            "that",
            "after",
            "over",
            "into",
            "up",
            "down",
            "says",
            "said",
            "new",
            "vs",
        )

    fun similarity(
        a: String,
        b: String,
        language: Language,
    ): Double {
        val compactA = a.replace(" ", "")
        val compactB = b.replace(" ", "")
        if (compactA.length < MIN_LENGTH || compactB.length < MIN_LENGTH) return if (a == b && a.isNotEmpty()) 1.0 else 0.0
        val (x, y) =
            when (language) {
                Language.KO -> bigrams(compactA) to bigrams(compactB)
                Language.EN -> words(a) to words(b)
            }
        if (x.isEmpty() || y.isEmpty()) return if (a == b) 1.0 else 0.0
        val inter = x.intersect(y).size
        val union = x.union(y).size
        return inter.toDouble() / union.toDouble()
    }

    private fun bigrams(s: String): Set<String> = (0 until s.length - 1).map { s.substring(it, it + 2) }.toSet()

    private fun words(s: String): Set<String> = s.split(' ').filter { it.isNotBlank() && it !in STOPWORDS }.toSet()
}

/**
 * 공시의 정해진 키 (ADR-0021 6절 5번). DART는 `report_nm`(요약)에서 `[기재정정]` 같은 말머리를 뗀 값, EDGAR는 `form 설명`(제목의 `[티커]` 뒤).
 * 뉴스이거나 키를 만들 수 없으면 null이다.
 */
object DisclosureKey {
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

/**
 * 사건 묶기의 배정 규칙 (ADR-0021 6절, `cluster-v1`). LLM을 쓰지 않는 결정적 순수 함수다. 기사를 (발행 시각, ID) 순서로 하나씩 넣는다.
 * 애매하면 같은 사건으로 친다: 놓치는 것은 매수 기회이고, 같은 사건으로 두 번 사는 일은 생기지 않는다.
 */
object ClusterArticlesPolicy {
    const val ALGORITHM_VERSION = "cluster-v1"
    const val JOIN_SIMILARITY = 0.5
    const val AMBIGUOUS_SIMILARITY = 0.3
    const val RECENT_MEMBERS = 20
    val STOCK_OPEN_WINDOW: Duration = Duration.ofHours(48)
    val MARKET_WIDE_OPEN_WINDOW: Duration = Duration.ofHours(12)
    val AMBIGUOUS_WINDOW: Duration = Duration.ofHours(6)

    /** 이 대상과 종류의 묶음이 열려 있다고 보는 기간(마지막 구성원의 발행 시각부터). 공시는 키의 기간을 쓴다. */
    fun openWindow(
        target: ClusterTarget,
        kind: ArticleKind,
    ): Duration =
        if (kind == ArticleKind.DISCLOSURE) {
            DisclosureKey.DART_WINDOW
        } else if (target.symbol == null) {
            MARKET_WIDE_OPEN_WINDOW
        } else {
            STOCK_OPEN_WINDOW
        }

    /**
     * (기사, 대상) 하나를 배정한다. [open]은 같은 대상·같은 종류의 열린 묶음 후보다(기간은 여기서 다시 거른다).
     * [removeWords]는 그 대상의 종목 코드와 이름이다(같은 종목 묶음의 모든 제목이 공유해서 유사도를 부풀리므로 뺀다).
     */
    fun assign(
        article: ClusterArticle,
        target: ClusterTarget,
        open: List<OpenCluster>,
        removeWords: Collection<String>,
        now: Instant,
        newId: () -> UUID,
    ): ClusterAssignment {
        val window = openWindow(target, article.kind)
        val candidates =
            open.filter {
                it.cluster.kind == article.kind &&
                    it.cluster.target == target &&
                    !it.lastPublishedAt.isBefore(article.publishedAt.minus(window))
            }
        val scored = candidates.mapNotNull { c -> score(article, c, removeWords)?.let { c to it } }
        val best =
            scored
                .filter { (c, s) -> joins(article, c, s) }
                .sortedWith(
                    compareByDescending<Pair<OpenCluster, Score>> { it.second.similarity }
                        .thenBy { it.first.cluster.firstPublishedAt }
                        .thenBy { it.first.cluster.createdAt }
                        .thenBy { it.first.cluster.id },
                ).firstOrNull()
        if (best != null) {
            val (c, s) = best
            return ClusterAssignment(
                EventClusterMember(c.cluster.id, article.id, target, ALGORITHM_VERSION, ClusterRole.REPEAT, s.similarity, s.matched, now),
                null,
            )
        }
        val cluster = EventCluster(newId(), target, article.kind, article.id, article.publishedAt, ALGORITHM_VERSION, now)
        return ClusterAssignment(
            EventClusterMember(cluster.id, article.id, target, ALGORITHM_VERSION, ClusterRole.NEW, null, null, now),
            cluster,
        )
    }

    /** 견준 값: 가장 비슷한 구성원과의 유사도와 그 기사. */
    data class Score(
        val similarity: Double,
        val matched: UUID?,
    )

    private fun score(
        article: ClusterArticle,
        cluster: OpenCluster,
        removeWords: Collection<String>,
    ): Score? {
        val members = cluster.recentMembers.sortedByDescending { it.publishedAt }.take(RECENT_MEMBERS)
        if (members.isEmpty()) return null
        if (article.kind == ArticleKind.DISCLOSURE) {
            val key = DisclosureKey.of(article) ?: return null
            val window = DisclosureKey.window(article.sourceType) ?: return null
            val match =
                members.firstOrNull {
                    it.sourceType == article.sourceType &&
                        DisclosureKey.of(it) == key &&
                        Duration.between(it.publishedAt, article.publishedAt).abs() <= window
                } ?: return null
            return Score(1.0, match.id)
        }
        members.firstOrNull { it.url.isNotBlank() && it.url == article.url }?.let { return Score(1.0, it.id) }
        val mine = TitleNormalizer.normalize(article.title, removeWords)
        return members
            .map { m -> Score(TitleSimilarity.similarity(mine, TitleNormalizer.normalize(m.title, removeWords), article.language), m.id) }
            .sortedWith(compareByDescending<Score> { it.similarity }.thenBy { it.matched })
            .first()
    }

    private fun joins(
        article: ClusterArticle,
        cluster: OpenCluster,
        s: Score,
    ): Boolean =
        when {
            s.similarity >= JOIN_SIMILARITY -> true
            s.similarity >= AMBIGUOUS_SIMILARITY ->
                Duration.between(cluster.lastPublishedAt, article.publishedAt).abs() <= AMBIGUOUS_WINDOW
            else -> false
        }

    /** 기사의 대상: 붙은 종목마다 하나, 없으면 시장 전체 하나(판정과 같다). */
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

/** 사건 묶음 저장소. 넣기만 한다. */
interface EventClusterRepository {
    /** 아직 이 알고리즘으로 묶지 않은 기사, (발행 시각, ID) 순서. [since] 뒤에 발행된 것만. */
    fun unclustered(
        since: Instant,
        limit: Int,
    ): List<Pair<ClusterArticle, List<ClusterTarget>>>

    /** 같은 대상·종류에서 마지막 구성원 발행이 [lastAfter] 이후인 묶음과 그 최근 구성원. */
    fun openClusters(
        target: ClusterTarget,
        kind: ArticleKind,
        lastAfter: Instant,
    ): List<OpenCluster>

    /** 한 기사의 배정을 한 트랜잭션으로 넣는다. 이미 있으면(다른 실행이 먼저 넣음) 아무것도 하지 않는다. */
    fun save(assignments: List<ClusterAssignment>)
}
