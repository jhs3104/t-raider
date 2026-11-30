package com.traid.evaluation.infra.persistence

import com.traid.agent.query.AgentScoringQuery
import com.traid.evaluation.command.domain.entity.AgentOutcome
import com.traid.evaluation.command.domain.repository.AgentOutcomeRepository
import com.traid.evaluation.command.domain.service.DeliberationComparison
import com.traid.evaluation.command.domain.service.PathComparisonPolicy
import com.traid.evaluation.command.domain.service.SampleStats
import com.traid.evaluation.command.domain.vo.DeliberationPair
import com.traid.evaluation.command.domain.vo.ScoredVariant
import com.traid.evaluation.query.AgentAccuracyQuery
import com.traid.evaluation.query.AgentAccuracyRowView
import com.traid.evaluation.query.AgentAccuracyView
import com.traid.evaluation.query.ComparisonCosts
import com.traid.evaluation.query.DeliberationComparisonView
import com.traid.evaluation.query.DeliberationPairRowView
import com.traid.evaluation.query.MoodBaselineView
import com.traid.evaluation.query.PathSampleView
import com.traid.evaluation.query.ReviewHitsView
import com.traid.evaluation.query.SameEventCellView
import com.traid.judgment.query.JudgmentQuery
import com.traid.judgment.query.VerdictView
import com.traid.news.query.EventClusterQuery
import org.springframework.dao.DuplicateKeyException
import org.springframework.jdbc.core.JdbcTemplate
import java.math.BigDecimal
import java.math.RoundingMode
import java.sql.Date
import java.sql.Timestamp
import java.time.Instant
import java.time.LocalDate
import java.util.UUID

private const val IN_CHUNK = 500

private fun placeholders(n: Int) = List(n) { "?" }.joinToString(",")

/** 에이전트 채점 표(evaluation 컨텍스트 소유, ADR-0021 9절). 넣기만 한다. */
class JdbcAgentOutcomeStore(
    private val jdbc: JdbcTemplate,
) : AgentOutcomeRepository {
    override fun insert(outcome: AgentOutcome): Boolean {
        val o = outcome
        return try {
            jdbc.update(
                """insert into agent_outcome (message_id, variant, horizon_days, agent, model_id, prompt_version, market, symbol, label, probability,
                       withheld, late, reference_day, reference_price, end_day, return_value, benchmark_return, excess, hit, actionable, evaluated_at)
                   values (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)""",
                o.messageId,
                o.variant.wire,
                o.horizonDays,
                o.agent.name,
                o.modelId,
                o.promptVersion,
                o.market.name,
                o.symbol,
                o.label,
                o.probability,
                o.withheld,
                o.late,
                Date.valueOf(o.referenceDay),
                o.referencePrice,
                Date.valueOf(o.endDay),
                o.returnValue,
                o.benchmarkReturn,
                o.excess,
                o.hit,
                o.actionable,
                Timestamp.from(o.evaluatedAt),
            ) > 0
        } catch (_: DuplicateKeyException) {
            false
        }
    }

    override fun scoredKeys(messageIds: Collection<UUID>): Set<Triple<UUID, ScoredVariant, Int>> =
        messageIds
            .distinct()
            .chunked(IN_CHUNK)
            .flatMap { chunk ->
                jdbc.query(
                    "select message_id, variant, horizon_days from agent_outcome where message_id in (${placeholders(chunk.size)})",
                    { rs, _ ->
                        val variant = ScoredVariant.entries.first { it.wire == rs.getString(2) }
                        Triple(rs.getObject(1, UUID::class.java), variant, rs.getInt(3))
                    },
                    *chunk.toTypedArray(),
                )
            }.toSet()
}

/**
 * 에이전트 적중률과 판정 경로와의 비교 (ADR-0021 9절). 자기 표(`agent_outcome`, `outcome`)를 읽고, 판정의 방향·종목은 판정 컨텍스트의
 * 공개 조회로, 의견을 부른 묶음은 agent·news의 공개 조회로 붙인다. 다른 컨텍스트의 표를 직접 읽지 않는다.
 */
class JdbcAgentAccuracyQuery(
    private val jdbc: JdbcTemplate,
    private val judgments: JudgmentQuery,
    private val scoring: AgentScoringQuery,
    private val clusters: EventClusterQuery,
    private val costs: ComparisonCosts = ComparisonCosts.DEFAULT,
) : AgentAccuracyQuery {
    private class Row(
        val messageId: UUID,
        val variant: String,
        val horizon: Int,
        val agent: String,
        val modelId: String,
        val promptVersion: String,
        val market: String,
        val symbol: String,
        val label: String,
        val probability: BigDecimal,
        val withheld: Boolean,
        val late: Boolean,
        val referenceDay: LocalDate,
        val excess: BigDecimal?,
        val hit: Boolean?,
        val returnValue: BigDecimal?,
    )

    private fun rows(): List<Row> =
        jdbc.query(
            """select message_id, variant, horizon_days, agent, model_id, prompt_version, market, symbol, label, probability, withheld, late,
                      reference_day, excess, hit, return_value
               from agent_outcome""",
        ) { rs, _ ->
            Row(
                rs.getObject("message_id", UUID::class.java),
                rs.getString("variant"),
                rs.getInt("horizon_days"),
                rs.getString("agent"),
                rs.getString("model_id"),
                rs.getString("prompt_version"),
                rs.getString("market"),
                rs.getString("symbol"),
                rs.getString("label"),
                rs.getBigDecimal("probability"),
                rs.getBoolean("withheld"),
                rs.getBoolean("late"),
                rs.getDate("reference_day").toLocalDate(),
                rs.getBigDecimal("excess"),
                rs.getObject("hit")?.let { rs.getBoolean("hit") },
                rs.getBigDecimal("return_value"),
            )
        }

    override fun accuracy(): AgentAccuracyView {
        val (costKrPct, costUsPct) = runCatching { costs.roundTripPct() }.getOrDefault(ComparisonCosts.DEFAULT.roundTripPct())
        val all = rows()
        val table =
            all
                .groupBy { listOf(it.agent, it.variant, it.modelId, it.promptVersion, it.horizon.toString()) }
                .map { (k, list) ->
                    val counted = list.filter { !it.withheld && !it.late && it.hit != null }
                    val hits = counted.count { it.hit == true }
                    AgentAccuracyRowView(
                        agent = k[0],
                        variant = k[1],
                        modelId = k[2],
                        promptVersion = k[3],
                        horizonDays = k[4].toInt(),
                        judged = counted.size,
                        hits = hits,
                        hitRate = rate(hits, counted.size),
                        withheld = list.count { it.withheld },
                        late = list.count { it.late },
                        meanExcess = mean(counted.mapNotNull { it.excess }),
                    )
                }.sortedWith(compareBy({ it.agent }, { it.variant }, { it.modelId }, { it.promptVersion }, { it.horizonDays }))
        val moods = all.filter { it.agent == "MARKET_MOOD" && it.variant == ScoredVariant.COMBINED.wire }
        val baseline =
            moods
                .groupBy { it.market }
                .map { (market, list) ->
                    val days = list.distinctBy { it.referenceDay }
                    val up = days.count { (it.returnValue ?: BigDecimal.ZERO).signum() > 0 }
                    MoodBaselineView(market, days.size, up, rate(up, days.size))
                }.sortedBy { it.market }

        val mainOpinions5 = all.filter { it.agent == "TRADE_OPINION" && it.variant == ScoredVariant.MAIN.wire && it.horizon == 5 }
        val items =
            mainOpinions5
                .map { it.messageId }
                .chunked(IN_CHUNK)
                .flatMap { scoring.scoringItems(it) }
                .associateBy { it.messageId }
        // 판정 경로와의 비교는 한 번짜리 의견만 쓴다. 협의의 최종은 같은 사건의 짝이라 넣으면 두 번 센다(협의는 아래 표가 따로 잰다).
        val opinions5 = mainOpinions5.filter { items[it.messageId]?.step == null }
        // 비교 기간: 의견 opinion-v1을 처음 저장한 날부터(채점된 의견 가운데 가장 이른 것).
        val since =
            opinions5
                .filter { it.promptVersion == PathComparisonPolicy.FIRST_OPINION_PROMPT_VERSION }
                .mapNotNull { items[it.messageId]?.createdAt }
                .minOrNull()
        val independent = if (since == null) emptyList() else independent(opinions5, since, costKrPct, costUsPct)
        val sameEvent = sameEvent(opinions5)
        val deliberation = deliberation(all, mainOpinions5)
        return AgentAccuracyView(
            rows = table,
            moodBaseline = baseline,
            comparisonSince = since,
            independent = independent,
            sameEvent = sameEvent,
            notes =
                listOf(
                    "판정은 기사 발행 시각의 가격으로, 의견은 의견 시각의 가격으로 잽니다. 같은 사건에서 판정이 의견보다 유리한 가격에 채점됩니다.",
                    "미국 분위기는 나스닥 전날 종가에서 그날 종가까지 잽니다(FRED 시가를 믿을 수 없어 장 시작의 갭을 포함합니다).",
                    "판단 보류·unknown과 늦은 메시지는 적중률에서 빼고 수만 셉니다.",
                ),
            deliberation = deliberation,
        )
    }

    /**
     * 협의의 초안 vs 최종 (ADR-0022 4절). 같은 협의의 초안(`draft`)과 최종(`main`)을 둘 다 5거래일로 채점한 짝만 센다. 늦은 것은 뺀다.
     * 판단 보류는 방향이 있으므로 짝에 넣는다(최종이 확률을 내려 보류가 된 경우를 빼면 검토의 효과가 가려진다).
     */
    private fun deliberation(
        all: List<Row>,
        mainOpinions5: List<Row>,
    ): DeliberationComparisonView {
        val drafts = all.filter { it.agent == "TRADE_OPINION" && it.variant == ScoredVariant.DRAFT.wire && it.horizon == 5 }
        if (drafts.isEmpty()) return DeliberationComparisonView.EMPTY
        val draftItems =
            drafts
                .map { it.messageId }
                .chunked(IN_CHUNK)
                .flatMap { scoring.scoringItems(it) }
                .associateBy { it.messageId }
        val deliberationIds = draftItems.values.mapNotNull { it.deliberationId }.distinct()
        val summaries = deliberationIds.chunked(IN_CHUNK).flatMap { scoring.deliberations(it) }
        val draftById = drafts.associateBy { it.messageId }
        val finalById = mainOpinions5.associateBy { it.messageId }
        val pairs =
            summaries.mapNotNull { d ->
                val draft = d.draftMessageId?.let { draftById[it] } ?: return@mapNotNull null
                val final = d.finalMessageId?.let { finalById[it] } ?: return@mapNotNull null
                if (draft.late || final.late || draft.hit == null || final.hit == null) return@mapNotNull null
                DeliberationPair(d.challenged, d.challenges, d.followUpRequest, draft.hit, final.hit)
            }
        val review = DeliberationComparison.review(pairs)
        return DeliberationComparisonView(
            rows =
                DeliberationComparison.rows(pairs).map {
                    DeliberationPairRowView(
                        group = it.group,
                        key = it.key,
                        n = it.n,
                        draftHits = it.draftHits,
                        finalHits = it.finalHits,
                        draftHitRate = rate(it.draftHits, it.n),
                        finalHitRate = rate(it.finalHits, it.n),
                        finalBetter = it.finalBetter,
                        finalWorse = it.finalWorse,
                        finalBetterRate = rate(it.finalBetter, it.n),
                    )
                },
            review =
                ReviewHitsView(
                    challengedN = review.challengedN,
                    challengeRight = review.challengeRight,
                    challengeRightRate = rate(review.challengeRight, review.challengedN),
                    unchallengedN = review.unchallengedN,
                    noChallengeRight = review.noChallengeRight,
                    noChallengeRightRate = rate(review.noChallengeRight, review.unchallengedN),
                ),
            notes =
                listOf(
                    "초안과 최종은 같은 사건을 같은 방법(5거래일 초과수익)으로 잰 짝입니다. 늦은 협의와 닫힌 협의(최종 없음)는 뺍니다.",
                    "검토가 반박하지 않아 초안을 그대로 옮긴 최종은 초안과 결과가 같습니다.",
                    "1단계(그림자)에서 엔진은 협의의 최종을 쓰지 않고 한 번짜리 의견(opinion-v2)을 씁니다.",
                ),
        )
    }

    private fun independent(
        opinions5: List<Row>,
        since: Instant,
        costKrPct: BigDecimal,
        costUsPct: BigDecimal,
    ): List<PathSampleView> {
        fun cost(market: String) = if (market == "US") costUsPct else costKrPct
        val sinceDay = since.atZone(java.time.ZoneOffset.UTC).toLocalDate()
        val ops = opinions5.filter { PathComparisonPolicy.inSample(it.withheld, it.late, it.probability, it.excess != null) }
        val opinionRows =
            listOf("buy", "sell").map { label ->
                val list = ops.filter { it.label == label }
                sample(
                    "opinion",
                    label,
                    list.map { Triple(it.excess!!, it.market, it.symbol to it.referenceDay) },
                    list.count {
                        it.hit ==
                            true
                    },
                    ::cost,
                )
            }
        val primary = judgments.primaryModelId()
        val judged =
            jdbc.query(
                """select judgment_id, market, excess_5d, hit_5d, reference_day from outcome
                   where model_id = ? and probability >= ? and withheld = false and late = false and actionable = true
                     and excess_5d is not null and reference_day >= ?""",
                { rs, _ ->
                    JudgedRow(
                        rs.getObject(1, UUID::class.java),
                        rs.getString(2),
                        rs.getBigDecimal(3),
                        rs.getObject(4)?.let { rs.getBoolean(4) },
                        rs.getDate(5).toLocalDate(),
                    )
                },
                primary,
                PathComparisonPolicy.MIN_PROBABILITY,
                Date.valueOf(sinceDay),
            )
        val views =
            judged
                .map { it.id }
                .chunked(IN_CHUNK)
                .flatMap { judgments.byIds(it) }
                .associateBy { it.id }
        val judgmentRows =
            listOf(VerdictView.POSITIVE to "positive", VerdictView.NEGATIVE to "negative").map { (verdict, label) ->
                val list = judged.filter { views[it.id]?.let { v -> v.verdict == verdict && !v.backfill } == true }
                sample(
                    "judgment",
                    label,
                    list.map { Triple(it.excess, it.market, (views[it.id]?.targetSymbol?.value ?: "") to it.day) },
                    list.count { it.hit == true },
                    ::cost,
                )
            }
        return judgmentRows + opinionRows
    }

    private class JudgedRow(
        val id: UUID,
        val market: String,
        val excess: BigDecimal,
        val hit: Boolean?,
        val day: LocalDate,
    )

    private fun sample(
        path: String,
        label: String,
        values: List<Triple<BigDecimal, String, Pair<String, LocalDate>>>,
        hits: Int,
        cost: (String) -> BigDecimal,
    ): PathSampleView {
        val net = values.map { SampleStats.netOfCost(it.first, cost(it.second)) }
        val summary = SampleStats.summarize(net)
        return PathSampleView(
            path = path,
            label = label,
            n = values.size,
            hitRate = rate(hits, values.size),
            meanExcess = mean(values.map { it.first }),
            meanNetExcess = summary.mean,
            ci95LowerNetExcess = summary.ci95Lower,
            symbols = values.map { it.third.first }.distinct().size,
            days = values.map { it.third.second }.distinct().size,
        )
    }

    /** 의견을 부른 묶음마다 (첫 기사의 주 판정자 판정, 그 의견). 판정의 5거래일 적중은 판정 채점(outcome)에서 읽는다. */
    private fun sameEvent(opinions5: List<Row>): List<SameEventCellView> {
        if (opinions5.isEmpty()) return emptyList()
        val items =
            opinions5
                .map { it.messageId }
                .chunked(IN_CHUNK)
                .flatMap { scoring.scoringItems(it) }
                .associateBy { it.messageId }
        val clusterIds = items.values.mapNotNull { it.triggerClusterId }
        val clusterById = clusterIds.chunked(IN_CHUNK).flatMap { clusters.clusters(it) }.associateBy { it.id }
        val firstArticles = clusterById.values.map { it.firstArticleId }
        val primary = judgments.primaryModelId()
        val byArticle = if (firstArticles.isEmpty()) emptyMap() else judgments.forArticles(firstArticles)

        data class Pairing(
            val judgment: String,
            val opinion: String,
            val judgmentHit: Boolean?,
            val opinionHit: Boolean?,
        )
        val pairings =
            opinions5.mapNotNull { o ->
                val item = items[o.messageId] ?: return@mapNotNull null
                val cluster = item.triggerClusterId?.let { clusterById[it] } ?: return@mapNotNull null
                val j =
                    byArticle[cluster.firstArticleId]
                        ?.filter { it.modelId == primary && it.targetSymbol?.value == o.symbol }
                        ?.maxByOrNull { it.judgedAt }
                Pairing(
                    judgment =
                        when {
                            j == null -> "none"
                            j.withheld -> "withheld"
                            else -> j.verdict.name.lowercase()
                        },
                    opinion = o.label,
                    judgmentHit = j?.let { judgmentHit(it.id) },
                    opinionHit = if (o.withheld || o.late) null else o.hit,
                )
            }
        return pairings
            .groupBy { it.judgment to it.opinion }
            .map { (k, list) ->
                SameEventCellView(
                    judgment = k.first,
                    opinion = k.second,
                    pairs = list.size,
                    judgmentScored = list.count { it.judgmentHit != null },
                    judgmentHits = list.count { it.judgmentHit == true },
                    opinionScored = list.count { it.opinionHit != null },
                    opinionHits = list.count { it.opinionHit == true },
                )
            }.sortedWith(compareBy({ it.judgment }, { it.opinion }))
    }

    private fun judgmentHit(id: UUID): Boolean? =
        jdbc
            .query("select hit_5d from outcome where judgment_id = ?", { rs, _ -> rs.getObject(1)?.let { rs.getBoolean(1) } }, id)
            .firstOrNull()

    private fun rate(
        n: Int,
        d: Int,
    ): BigDecimal? = if (d == 0) null else BigDecimal(n).divide(BigDecimal(d), 4, RoundingMode.HALF_UP)

    private fun mean(xs: List<BigDecimal>): BigDecimal? =
        if (xs.isEmpty()) null else xs.fold(BigDecimal.ZERO) { a, b -> a.add(b) }.divide(BigDecimal(xs.size), 8, RoundingMode.HALF_UP)
}
