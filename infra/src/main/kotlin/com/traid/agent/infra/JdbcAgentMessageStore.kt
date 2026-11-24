package com.traid.agent.infra

import com.traid.agent.command.application.AgentLlm
import com.traid.agent.command.application.AgentStatusBoard
import com.traid.agent.command.domain.AgentKind
import com.traid.agent.command.domain.AgentMessage
import com.traid.agent.command.domain.AgentMessageInput
import com.traid.agent.command.domain.AgentMessageRepository
import com.traid.agent.command.domain.AgentRejection
import com.traid.agent.command.domain.AgentRejectionRepository
import com.traid.agent.command.domain.CanonicalJson
import com.traid.agent.command.domain.Impact
import com.traid.agent.command.domain.InputKind
import com.traid.agent.command.domain.MoodState
import com.traid.agent.command.domain.OpinionAction
import com.traid.agent.command.domain.TriggerKind
import com.traid.agent.query.AgentInputView
import com.traid.agent.query.AgentKindView
import com.traid.agent.query.AgentMessageFilter
import com.traid.agent.query.AgentMessageQuery
import com.traid.agent.query.AgentMessageView
import com.traid.agent.query.AgentScoringItemView
import com.traid.agent.query.AgentScoringQuery
import com.traid.agent.query.AgentStatsView
import com.traid.agent.query.AgentSummaryView
import com.traid.agent.query.ImpactView
import com.traid.agent.query.InputKindView
import com.traid.agent.query.MoodStateView
import com.traid.agent.query.OpinionActionView
import com.traid.agent.query.OpinionQueueView
import com.traid.agent.query.RejectionCountView
import com.traid.common.Market
import com.traid.common.Symbol
import com.traid.support.http.HttpClients
import org.springframework.dao.DuplicateKeyException
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.support.TransactionTemplate
import tools.jackson.databind.JsonNode
import java.math.BigDecimal
import java.math.RoundingMode
import java.sql.Date
import java.sql.ResultSet
import java.sql.Timestamp
import java.time.Instant
import java.time.LocalDate
import java.util.UUID

private const val MARKET_WIDE = ""
private const val IN_CHUNK = 500

private fun placeholders(n: Int) = List(n) { "?" }.joinToString(",")

private fun <T> JdbcTemplate.inChunks(
    ids: Collection<Any>,
    block: (List<Any>) -> List<T>,
): List<T> = ids.distinct().chunked(IN_CHUNK).flatMap(block)

/** jsonb 글자를 Map·List·BigDecimal 등으로 읽는다. */
internal fun jsonToPlain(text: String?): Any? = text?.let { plain(HttpClients.json.readTree(it)) }

private fun plain(node: JsonNode): Any? =
    when {
        node.isObject -> node.properties().associate { it.key to plain(it.value) }
        // Jackson 3의 JsonNode.map은 노드 자신에 함수를 적용하므로(원소가 아니다) 원소를 번호로 읽는다.
        node.isArray -> (0 until node.size()).map { plain(node.get(it)) }
        node.isNumber -> node.decimalValue()
        node.isString -> node.asString()
        node.isBoolean -> node.booleanValue()
        else -> null
    }

@Suppress("UNCHECKED_CAST")
private fun jsonMap(text: String?): Map<String, Any?> = (jsonToPlain(text) as? Map<String, Any?>).orEmpty()

/**
 * 에이전트 메시지 표(agent 컨텍스트 소유). 넣기만 한다: 메시지와 입력 링크를 한 트랜잭션으로 넣고, 고치거나 지우는 문장은 없다.
 * PostgreSQL에서는 DB 트리거가 UPDATE·DELETE를 거절하고 조건부 유일 인덱스가 중복을 막는다(ADR-0021 3절).
 * H2(fake)에는 그 둘이 없으므로 넣기 전에 같은 판단이 있는지 코드가 한 번 더 본다.
 */
class JdbcAgentMessageStore(
    private val jdbc: JdbcTemplate,
    transactions: PlatformTransactionManager,
    private val llm: AgentLlm,
    private val board: AgentStatusBoard,
) : AgentMessageRepository,
    AgentMessageQuery,
    AgentScoringQuery {
    private val tx = TransactionTemplate(transactions)
    private val postgres: Boolean by lazy {
        jdbc.execute { c: java.sql.Connection -> c.metaData.databaseProductName.contains("PostgreSQL", ignoreCase = true) } ?: false
    }
    private val json: String get() = if (postgres) "cast(? as jsonb)" else "?"

    override fun insert(message: AgentMessage): Boolean =
        try {
            tx.execute {
                if (duplicate(message)) {
                    it.setRollbackOnly()
                    false
                } else {
                    write(message)
                    true
                }
            } ?: false
        } catch (_: DuplicateKeyException) {
            false
        }

    private fun duplicate(m: AgentMessage): Boolean {
        val same =
            when (m.agent) {
                AgentKind.DISCLOSURE ->
                    jdbc.queryForObject(
                        "select count(*) from agent_message where agent = 'DISCLOSURE' and subject_article_id = ? and model_id = ? and prompt_version = ?",
                        Int::class.java,
                        m.subjectArticleId,
                        m.modelId,
                        m.promptVersion,
                    )
                AgentKind.MARKET_MOOD ->
                    jdbc.queryForObject(
                        "select count(*) from agent_message where agent = 'MARKET_MOOD' and market = ? and session_date = ? and prompt_version = ?",
                        Int::class.java,
                        m.market.name,
                        Date.valueOf(m.sessionDate),
                        m.promptVersion,
                    )
                AgentKind.TRADE_OPINION -> {
                    val refs = m.inputs.filter { it.kind == InputKind.TRIGGER_CLUSTER }.map { it.ref }
                    jdbc.queryForObject(
                        "select count(*) from agent_message_input where input_kind = 'TRIGGER_CLUSTER' and input_ref in (${placeholders(
                            refs.size,
                        )})",
                        Int::class.java,
                        *refs.toTypedArray(),
                    )
                }
            }
        return (same ?: 0) > 0
    }

    private fun write(m: AgentMessage) {
        jdbc.update(
            """insert into agent_message (id, agent, model_id, prompt_version, rule_version, market, symbol, session_date, subject_article_id,
                   trigger_cluster_id, label, probability, threshold, withheld, late, payload, input_snapshot, input_hash, trigger_kind,
                   latency_ms, created_at)
               values (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, $json, $json, ?, ?, ?, ?)""",
            m.id,
            m.agent.name,
            m.modelId,
            m.promptVersion,
            m.ruleVersion,
            m.market.name,
            m.symbol?.value ?: MARKET_WIDE,
            m.sessionDate?.let(Date::valueOf),
            m.subjectArticleId,
            m.triggerClusterId,
            m.label,
            m.probability,
            m.threshold,
            m.withheld,
            m.late,
            CanonicalJson.write(m.payload),
            CanonicalJson.write(m.inputSnapshot),
            m.inputHash,
            m.triggerKind.name,
            m.latencyMs,
            Timestamp.from(m.createdAt),
        )
        for (input in m.inputs.distinct()) {
            jdbc.update(
                "insert into agent_message_input (message_id, input_kind, input_ref) values (?, ?, ?)",
                m.id,
                input.kind.name,
                input.ref,
            )
        }
    }

    // ---- 저장소(agent 안에서 쓰는 읽기) ----

    private val select =
        """select id, agent, model_id, prompt_version, rule_version, market, symbol, session_date, subject_article_id, trigger_cluster_id,
                  label, probability, threshold, withheld, late, payload, input_snapshot, trigger_kind, latency_ms, created_at
           from agent_message"""

    private class Row(
        val id: UUID,
        val agent: AgentKind,
        val modelId: String,
        val promptVersion: String,
        val ruleVersion: String?,
        val market: Market,
        val symbol: Symbol?,
        val sessionDate: LocalDate?,
        val subjectArticleId: UUID?,
        val triggerClusterId: UUID?,
        val label: String,
        val probability: BigDecimal,
        val threshold: BigDecimal,
        val withheld: Boolean,
        val late: Boolean,
        val payload: Map<String, Any?>,
        val inputSnapshot: Map<String, Any?>,
        val triggerKind: TriggerKind,
        val latencyMs: Int?,
        val createdAt: Instant,
    )

    private fun row(rs: ResultSet) =
        Row(
            id = rs.getObject("id", UUID::class.java),
            agent = AgentKind.valueOf(rs.getString("agent")),
            modelId = rs.getString("model_id"),
            promptVersion = rs.getString("prompt_version"),
            ruleVersion = rs.getString("rule_version"),
            market = Market.valueOf(rs.getString("market")),
            symbol = rs.getString("symbol").takeIf { it != MARKET_WIDE }?.let(::Symbol),
            sessionDate = rs.getDate("session_date")?.toLocalDate(),
            subjectArticleId = rs.getObject("subject_article_id", UUID::class.java),
            triggerClusterId = rs.getObject("trigger_cluster_id", UUID::class.java),
            label = rs.getString("label"),
            probability = rs.getBigDecimal("probability"),
            threshold = rs.getBigDecimal("threshold"),
            withheld = rs.getBoolean("withheld"),
            late = rs.getBoolean("late"),
            payload = jsonMap(rs.getString("payload")),
            inputSnapshot = jsonMap(rs.getString("input_snapshot")),
            triggerKind = TriggerKind.valueOf(rs.getString("trigger_kind")),
            latencyMs = rs.getObject("latency_ms")?.let { rs.getInt("latency_ms") },
            createdAt = rs.getTimestamp("created_at").toInstant(),
        )

    private fun rows(
        where: String,
        vararg args: Any?,
    ): List<Row> = jdbc.query("$select where $where", { rs, _ -> row(rs) }, *args)

    private fun inputsOf(ids: Collection<UUID>): Map<UUID, List<AgentMessageInput>> =
        jdbc
            .inChunks(ids.map { it as Any }) { chunk ->
                jdbc.query(
                    "select message_id, input_kind, input_ref from agent_message_input where message_id in (${placeholders(chunk.size)})",
                    {
                        rs,
                        _,
                        ->
                        rs.getObject(1, UUID::class.java) to AgentMessageInput(InputKind.valueOf(rs.getString(2)), rs.getString(3))
                    },
                    *chunk.toTypedArray(),
                )
            }.groupBy({ it.first }, { it.second })

    private fun messages(list: List<Row>): List<AgentMessage> {
        if (list.isEmpty()) return emptyList()
        val inputs = inputsOf(list.map { it.id })
        return list.mapNotNull { r ->
            runCatching {
                AgentMessage(
                    r.id,
                    r.agent,
                    r.modelId,
                    r.promptVersion,
                    r.ruleVersion,
                    r.market,
                    r.symbol,
                    r.sessionDate,
                    r.subjectArticleId,
                    r.triggerClusterId,
                    r.label,
                    r.probability,
                    r.threshold,
                    r.withheld,
                    r.late,
                    r.payload,
                    r.inputSnapshot,
                    r.triggerKind,
                    r.latencyMs,
                    r.createdAt,
                    inputs[r.id].orEmpty(),
                )
            }.getOrNull()
        }
    }

    override fun assessedArticles(
        articleIds: Collection<UUID>,
        modelId: String,
        promptVersion: String,
    ): Set<UUID> =
        jdbc
            .inChunks(articleIds.map { it as Any }) { chunk ->
                jdbc.query(
                    """select subject_article_id from agent_message where agent = 'DISCLOSURE' and model_id = ? and prompt_version = ?
                       and subject_article_id in (${placeholders(chunk.size)})""",
                    { rs, _ -> rs.getObject(1, UUID::class.java) },
                    modelId,
                    promptVersion,
                    *chunk.toTypedArray(),
                )
            }.toSet()

    override fun disclosuresFor(articleIds: Collection<UUID>): List<AgentMessage> =
        messages(
            jdbc
                .inChunks(articleIds.map { it as Any }) { chunk ->
                    rows("agent = 'DISCLOSURE' and subject_article_id in (${placeholders(chunk.size)})", *chunk.toTypedArray())
                }.sortedWith(compareBy<Row> { it.createdAt }.thenBy { it.id }),
        )

    override fun mood(
        market: Market,
        sessionDate: LocalDate,
        promptVersion: String,
    ): AgentMessage? =
        messages(
            rows(
                "agent = 'MARKET_MOOD' and market = ? and session_date = ? and prompt_version = ? order by created_at desc",
                market.name,
                Date.valueOf(sessionDate),
                promptVersion,
            ).take(1),
        ).firstOrNull()

    override fun latestMood(
        market: Market,
        asOf: Instant,
    ): AgentMessage? =
        messages(
            rows(
                "agent = 'MARKET_MOOD' and market = ? and created_at <= ? order by created_at desc, id limit 1",
                market.name,
                Timestamp.from(asOf),
            ),
        ).firstOrNull()

    override fun consumedTriggerClusters(clusterIds: Collection<UUID>): Set<UUID> =
        jdbc
            .inChunks(clusterIds.map { it.toString() }) { chunk ->
                jdbc.query(
                    "select input_ref from agent_message_input where input_kind = 'TRIGGER_CLUSTER' and input_ref in (${placeholders(
                        chunk.size,
                    )})",
                    { rs, _ -> UUID.fromString(rs.getString(1)) },
                    *chunk.toTypedArray(),
                )
            }.toSet()

    override fun latestOpinionAt(targets: Collection<Pair<Market, Symbol>>): Map<Pair<Market, Symbol>, Instant> {
        if (targets.isEmpty()) return emptyMap()
        val wanted = targets.toSet()
        return jdbc
            .inChunks(targets.map { it.second.value }) { chunk ->
                jdbc.query(
                    """select market, symbol, max(created_at) from agent_message
                       where agent = 'TRADE_OPINION' and symbol in (${placeholders(chunk.size)}) group by market, symbol""",
                    { rs, _ -> (Market.valueOf(rs.getString(1)) to Symbol(rs.getString(2))) to rs.getTimestamp(3).toInstant() },
                    *chunk.toTypedArray(),
                )
            }.filter { it.first in wanted }
            .toMap()
    }

    // ---- 공개 조회 (agent.query) ----

    private fun view(r: Row): AgentMessageView =
        AgentMessageView(
            id = r.id,
            agent = AgentKindView.valueOf(r.agent.name),
            modelId = r.modelId,
            promptVersion = r.promptVersion,
            ruleVersion = r.ruleVersion,
            market = r.market,
            symbol = r.symbol,
            sessionDate = r.sessionDate,
            subjectArticleId = r.subjectArticleId,
            triggerClusterId = r.triggerClusterId,
            label = r.label,
            opinionAction =
                if (r.agent ==
                    AgentKind.TRADE_OPINION
                ) {
                    OpinionAction.fromWire(r.label)?.let { OpinionActionView.valueOf(it.name) }
                } else {
                    null
                },
            moodState = if (r.agent == AgentKind.MARKET_MOOD) moodView(r.label) else null,
            disclosureImpact = if (r.agent == AgentKind.DISCLOSURE) Impact.fromWire(r.label)?.let { ImpactView.valueOf(it.name) } else null,
            probability = r.probability,
            threshold = r.threshold,
            withheld = r.withheld,
            late = r.late,
            reasons = reasonsOf(r),
            details = r.payload,
            triggerKind = r.triggerKind.name,
            latencyMs = r.latencyMs,
            createdAt = r.createdAt,
        )

    private fun reasonsOf(r: Row): List<String> {
        val direct = (r.payload["reasons"] as? List<*>)?.mapNotNull { it as? String }
        if (direct != null) return direct
        // 분위기는 LLM 부분의 근거만 있다.
        val llmPart = r.payload["llm"] as? Map<*, *> ?: return emptyList()
        return (llmPart["reasons"] as? List<*>)?.mapNotNull { it as? String }.orEmpty()
    }

    private fun moodView(wire: Any?): MoodStateView? = MoodState.fromWire(wire as? String)?.let { MoodStateView.valueOf(it.name) }

    override fun recent(
        filter: AgentMessageFilter,
        limit: Int,
    ): List<AgentMessageView> {
        val where = mutableListOf("1 = 1")
        val args = mutableListOf<Any?>()
        filter.agent?.let {
            where += "agent = ?"
            args += it.name
        }
        filter.symbol?.let {
            where += "symbol = ?"
            args += it.value
        }
        filter.market?.let {
            where += "market = ?"
            args += it.name
        }
        filter.from?.let {
            where += "created_at >= ?"
            args += Timestamp.from(it)
        }
        filter.to?.let {
            where += "created_at < ?"
            args += Timestamp.from(it)
        }
        args += limit.coerceIn(1, MAX_LIMIT)
        return rows("${where.joinToString(" and ")} order by created_at desc, id limit ?", *args.toTypedArray()).map(::view)
    }

    override fun byIds(ids: Collection<UUID>): List<AgentMessageView> =
        jdbc
            .inChunks(ids.map { it as Any }) { chunk -> rows("id in (${placeholders(chunk.size)})", *chunk.toTypedArray()) }
            .sortedWith(compareBy<Row> { it.createdAt }.thenBy { it.id })
            .map(::view)

    override fun inputs(messageId: UUID): List<AgentInputView> =
        inputsOf(listOf(messageId))[messageId]
            .orEmpty()
            .sortedWith(compareBy({ it.kind.ordinal }, { it.ref }))
            .map { AgentInputView(InputKindView.valueOf(it.kind.name), it.ref) }

    override fun usingInput(
        kind: InputKindView,
        ref: String,
    ): List<AgentMessageView> =
        rows(
            "id in (select message_id from agent_message_input where input_kind = ? and input_ref = ?) order by created_at, id",
            kind.name,
            ref,
        ).map(::view)

    override fun moodOn(
        market: Market,
        sessionDate: LocalDate,
    ): AgentMessageView? =
        rows(
            "agent = 'MARKET_MOOD' and market = ? and session_date = ? order by created_at desc, id limit 1",
            market.name,
            Date.valueOf(sessionDate),
        ).firstOrNull()
            ?.let(::view)

    override fun summary(since: Instant): AgentSummaryView {
        val t = Timestamp.from(since)
        val stats =
            jdbc.query(
                "select agent, withheld, late, latency_ms from agent_message where created_at >= ?",
                {
                    rs,
                    _,
                    ->
                    Triple(AgentKind.valueOf(rs.getString(1)), rs.getBoolean(2) to rs.getBoolean(3), rs.getObject(4)?.let { rs.getInt(4) })
                },
                t,
            )
        val rejections =
            jdbc.query(
                "select agent, reason, count(*) from agent_rejection where created_at >= ? group by agent, reason order by agent, reason",
                { rs, _ -> RejectionCountView(AgentKindView.valueOf(rs.getString(1)), rs.getString(2), rs.getInt(3)) },
                t,
            )
        val agents =
            AgentKind.entries.map { kind ->
                val mine = stats.filter { it.first == kind }
                val latencies = mine.mapNotNull { it.third }.sorted()
                val rejected = rejections.filter { it.agent.name == kind.name }.sumOf { it.count }
                AgentStatsView(
                    agent = AgentKindView.valueOf(kind.name),
                    messages = mine.size,
                    withheld = mine.count { it.second.first },
                    late = mine.count { it.second.second },
                    withheldRate = rate(mine.count { it.second.first }, mine.size),
                    latencyP50Ms = percentile(latencies, 0.5),
                    latencyP95Ms = percentile(latencies, 0.95),
                    rejected = rejected,
                    rejectedRate = rate(rejected, mine.size + rejected),
                )
            }
        val scan = board.lastScan()
        val plan = scan?.plan
        val queue =
            OpinionQueueView(
                at = scan?.at,
                enabled = scan?.enabled ?: llm.enabled,
                queued = plan?.queued ?: 0,
                running = plan?.jobs?.size ?: 0,
                waitingCooldown = plan?.waitingCooldown ?: 0,
                deferred = plan?.deferred ?: 0,
                skippedLate = plan?.skippedLate ?: 0,
                droppedQueueFull = plan?.droppedQueueFull ?: 0,
                givenUp = plan?.givenUp ?: 0,
                notEligible = plan?.notEligible.orEmpty(),
                lastFailure = scan?.failure,
                opinionsSinceStart = board.totals().opinions,
            )
        val alerts = mutableListOf<String>()
        if (!llm.enabled) alerts += "로컬 LLM(OLLAMA_BASE_URL, OLLAMA_MODEL)이 꺼져 있어 공시 판정과 매매 의견이 생기지 않습니다. 분위기는 숫자만으로 만듭니다"
        agents.filter { (it.rejectedRate ?: BigDecimal.ZERO) > ALERT_REJECTED }.forEach {
            alerts += "${it.agent}: 버린 출력이 5%를 넘었습니다(${it.rejected}건). 출고 규칙 파일에서 opinion.enabled를 끌 수 있습니다"
        }
        if (plan != null &&
            plan.queued + plan.droppedQueueFull > 0 &&
            plan.droppedQueueFull.toDouble() / (plan.queued + plan.droppedQueueFull) > ALERT_DROPPED
        ) {
            alerts += "의견 대기열에서 버린 작업이 10%를 넘었습니다(${plan.droppedQueueFull}건)"
        }
        return AgentSummaryView(since, llm.modelId, llm.enabled, agents, rejections, queue, alerts)
    }

    private fun rate(
        n: Int,
        d: Int,
    ): BigDecimal? = if (d == 0) null else BigDecimal(n).divide(BigDecimal(d), 4, RoundingMode.HALF_UP)

    private fun percentile(
        sorted: List<Int>,
        q: Double,
    ): Int? = if (sorted.isEmpty()) null else sorted[((sorted.size - 1) * q).toInt().coerceIn(0, sorted.size - 1)]

    // ---- 채점용 조회 (AgentScoringQuery) ----

    private fun scoring(r: Row): AgentScoringItemView =
        AgentScoringItemView(
            messageId = r.id,
            agent = AgentKindView.valueOf(r.agent.name),
            modelId = r.modelId,
            promptVersion = r.promptVersion,
            market = r.market,
            symbol = r.symbol,
            label = r.label,
            opinionAction =
                if (r.agent ==
                    AgentKind.TRADE_OPINION
                ) {
                    OpinionAction.fromWire(r.label)?.let { OpinionActionView.valueOf(it.name) }
                } else {
                    null
                },
            moodState = if (r.agent == AgentKind.MARKET_MOOD) moodView(r.label) else null,
            numericState = if (r.agent == AgentKind.MARKET_MOOD) moodView(r.payload["numericState"]) else null,
            llmState = if (r.agent == AgentKind.MARKET_MOOD) moodView(r.payload["llmState"]) else null,
            disclosureImpact = if (r.agent == AgentKind.DISCLOSURE) Impact.fromWire(r.label)?.let { ImpactView.valueOf(it.name) } else null,
            probability = r.probability,
            withheld = r.withheld,
            late = r.late,
            sessionDate = r.sessionDate,
            subjectArticleId = r.subjectArticleId,
            publishedAt = (r.inputSnapshot["published_at"] as? String)?.let { runCatching { Instant.parse(it) }.getOrNull() },
            triggerClusterId = r.triggerClusterId,
            createdAt = r.createdAt,
        )

    override fun after(
        createdAt: Instant?,
        messageId: UUID?,
        limit: Int,
    ): List<AgentScoringItemView> {
        val n = limit.coerceIn(1, MAX_LIMIT)
        val list =
            if (createdAt == null) {
                rows("1 = 1 order by created_at, id limit ?", n)
            } else {
                val t = Timestamp.from(createdAt)
                rows(
                    "(created_at > ? or (created_at = ? and id > ?)) order by created_at, id limit ?",
                    t,
                    t,
                    messageId ?: UUID(0, 0),
                    n,
                )
            }
        return list.map(::scoring)
    }

    override fun scoringItems(ids: Collection<UUID>): List<AgentScoringItemView> =
        jdbc
            .inChunks(ids.map { it as Any }) { chunk -> rows("id in (${placeholders(chunk.size)})", *chunk.toTypedArray()) }
            .map(::scoring)

    companion object {
        const val MAX_LIMIT = 500
        private val ALERT_REJECTED = BigDecimal("0.05")
        private const val ALERT_DROPPED = 0.10
    }
}

/** 버린 출력 표. 운영 기록이라 90일이 지나면 지운다(메시지가 아니므로 불변 규칙 밖이다). */
class JdbcAgentRejectionStore(
    private val jdbc: JdbcTemplate,
) : AgentRejectionRepository {
    override fun record(rejection: AgentRejection) {
        jdbc.update(
            """insert into agent_rejection (id, agent, model_id, prompt_version, market, symbol, trigger_ref, input_hash, reason, raw_excerpt, created_at)
               values (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)""",
            rejection.id,
            rejection.agent.name,
            rejection.modelId.take(100),
            rejection.promptVersion,
            rejection.market.name,
            rejection.symbol?.value ?: MARKET_WIDE,
            rejection.triggerRef,
            rejection.inputHash,
            rejection.reason.wire,
            rejection.rawExcerpt,
            Timestamp.from(rejection.createdAt),
        )
    }

    override fun attempts(
        agent: AgentKind,
        triggerRefs: Collection<String>,
    ): Map<String, Int> =
        jdbc
            .inChunks(triggerRefs.toList()) { chunk ->
                jdbc.query(
                    """select trigger_ref, count(*) from agent_rejection where agent = ? and trigger_ref in (${placeholders(chunk.size)})
                       group by trigger_ref""",
                    { rs, _ -> rs.getString(1) to rs.getInt(2) },
                    agent.name,
                    *chunk.toTypedArray(),
                )
            }.toMap()

    override fun purgeOlderThan(before: Instant): Int =
        jdbc.update("delete from agent_rejection where created_at < ?", Timestamp.from(before))
}
