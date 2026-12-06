package com.traid.agent.infra.persistence

import com.traid.agent.command.domain.entity.MeetingPost
import com.traid.agent.command.domain.entity.MeetingToolCall
import com.traid.agent.command.domain.entity.MeetingToolRequest
import com.traid.agent.command.domain.entity.MeetingTrigger
import com.traid.agent.command.domain.entity.SkippedMeetingTrigger
import com.traid.agent.command.domain.entity.TeamDecision
import com.traid.agent.command.domain.entity.TeamMeeting
import com.traid.agent.command.domain.entity.TeamMeetingEnd
import com.traid.agent.command.domain.repository.TeamMeetingRepository
import com.traid.agent.command.domain.vo.EventMeetingHistory
import com.traid.agent.command.domain.vo.MeetingSlot
import com.traid.agent.command.domain.vo.TeamPrompts
import com.traid.agent.command.domain.vo.TriggerSkipReason
import com.traid.common.CanonicalJson
import com.traid.common.Market
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.support.TransactionTemplate
import java.sql.Date
import java.sql.Timestamp
import java.time.Instant
import java.time.LocalDate
import java.util.UUID

/** 넣기만 한다(ADR-0037 8절). PostgreSQL에서는 트리거가 UPDATE·DELETE를 거절한다. 고치는 문장은 이 클래스에 없다. */
class JdbcTeamMeetingStore(
    private val jdbc: JdbcTemplate,
    transactions: PlatformTransactionManager,
) : TeamMeetingRepository {
    private val tx = TransactionTemplate(transactions)
    private val postgres: Boolean by lazy {
        jdbc.execute { c: java.sql.Connection -> c.metaData.databaseProductName.contains("PostgreSQL", ignoreCase = true) } ?: false
    }
    private val json: String get() = if (postgres) "cast(? as jsonb)" else "?"

    override fun insertMeeting(meeting: TeamMeeting) {
        val first = meeting.firstTrigger
        tx.executeWithoutResult {
            jdbc.update(
                """insert into team_meeting (id, market, session_date, slot, model_id, max_rounds, max_tool_requests, max_duration_seconds,
                       agenda_pool, started_at, trigger_kind, trigger_ref, trigger_delay_ms) values (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)""",
                meeting.id,
                meeting.market.name,
                Date.valueOf(meeting.sessionDate),
                meeting.slot.name,
                meeting.modelId,
                meeting.budget.maxRounds,
                meeting.budget.maxToolRequests,
                meeting.budget.maxDuration
                    .toSeconds()
                    .toInt(),
                meeting.agendaPool.joinToString(",") { it.value },
                Timestamp.from(meeting.startedAt),
                first?.kind?.name,
                first?.inputRef,
                meeting.triggerDelay?.toMillis(),
            )
            meeting.triggers.forEach { insertTrigger(it, meeting.id, null, meeting.startedAt) }
        }
    }

    override fun insertSkippedTriggers(skipped: List<SkippedMeetingTrigger>) {
        if (skipped.isEmpty()) return
        tx.executeWithoutResult { skipped.forEach { insertTrigger(it.trigger, null, it.reason, it.recordedAt) } }
    }

    private fun insertTrigger(
        t: MeetingTrigger,
        meetingId: UUID?,
        reason: TriggerSkipReason?,
        recordedAt: Instant,
    ) {
        jdbc.update(
            """insert into team_meeting_trigger (id, market, kind, symbol, index_id, input_ref, input_values, observed_at, meeting_id,
                   skip_reason, recorded_at, holding) values (?, ?, ?, ?, ?, ?, $json, ?, ?, ?, ?, ?)""",
            t.id,
            t.market.name,
            t.kind.name,
            t.symbol?.value,
            t.indexId,
            t.inputRef,
            CanonicalJson.write(t.values),
            Timestamp.from(t.observedAt),
            meetingId,
            reason?.name,
            Timestamp.from(recordedAt),
            t.holding,
        )
    }

    override fun recordedTriggerRefs(
        market: Market,
        inputRefs: Collection<String>,
    ): Set<String> {
        val refs = inputRefs.distinct()
        if (refs.isEmpty()) return emptySet()
        return refs
            .chunked(CHUNK)
            .flatMap { chunk ->
                jdbc.queryForList(
                    "select input_ref from team_meeting_trigger where market = ? and input_ref in (${chunk.joinToString(",") { "?" }})",
                    String::class.java,
                    market.name,
                    *chunk.toTypedArray(),
                )
            }.filterNotNull()
            .toSet()
    }

    override fun eventHistory(
        market: Market,
        sessionDate: LocalDate,
        since: Instant,
    ): EventMeetingHistory {
        val today =
            jdbc.queryForObject(
                "select count(*) from team_meeting where market = ? and session_date = ? and slot = 'EVENT'",
                Int::class.java,
                market.name,
                Date.valueOf(sessionDate),
            ) ?: 0
        // 끝 줄이 없는 회의(도중에 멈춘 것)는 시작 시각을 끝으로 본다.
        val lastEnd =
            jdbc
                .queryForObject(
                    """select max(coalesce(e.ended_at, m.started_at)) from team_meeting m
                       left join team_meeting_end e on e.meeting_id = m.id
                       where m.market = ? and m.session_date = ? and m.started_at >= ?""",
                    Timestamp::class.java,
                    market.name,
                    Date.valueOf(sessionDate),
                    Timestamp.from(since),
                )?.toInstant()
        val subjects =
            jdbc
                .queryForList(
                    """select coalesce(t.symbol, t.index_id) as subject, max(m.started_at) as at from team_meeting_trigger t
                       join team_meeting m on m.id = t.meeting_id
                       where t.market = ? and m.session_date = ? and m.started_at >= ?
                       group by coalesce(t.symbol, t.index_id)""",
                    market.name,
                    Date.valueOf(sessionDate),
                    Timestamp.from(since),
                ).associate { it["subject"] as String to instantOf(it["at"]) }
        // ADR-0041: 보유 종목 사건이 하나도 없는 사건 회의만 그 밖의 사건 회의로 센다.
        val others =
            jdbc.queryForObject(
                """select count(*) from team_meeting m where m.market = ? and m.session_date = ? and m.slot = 'EVENT'
                   and not exists (select 1 from team_meeting_trigger t where t.meeting_id = m.id and t.holding)""",
                Int::class.java,
                market.name,
                Date.valueOf(sessionDate),
            ) ?: 0
        return EventMeetingHistory(today, lastEnd, subjects, others)
    }

    private fun instantOf(v: Any?): Instant =
        when (v) {
            is Timestamp -> v.toInstant()
            is java.time.OffsetDateTime -> v.toInstant()
            is Instant -> v
            else -> error("timestamp: ${v?.javaClass}")
        }

    override fun insertPost(post: MeetingPost) {
        val f = post.fields
        val fields =
            f?.let {
                CanonicalJson.write(
                    mapOf(
                        "stances" to
                            it.stances.map { s ->
                                mapOf("symbol" to s.symbol.value, "stance" to s.stance.name, "confidence" to s.confidence)
                            },
                        "reasonCodes" to it.reasonCodes.map { c -> c.name },
                        "to" to if (it.to.isEmpty()) listOf(TeamPrompts.TO_ALL) else it.to.map { r -> r.name },
                        "readyToDecide" to it.readyToDecide,
                    ),
                )
            }
        jdbc.update(
            """insert into team_meeting_post (id, meeting_id, seq, role, phase, round, model_id, prompt_version, check_version, status,
                   text, fields, discard_reason, raw_excerpt, input_refs, input_hash, latency_ms, created_at)
               values (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, $json, ?, ?, $json, ?, ?, ?)""",
            post.id,
            post.meetingId,
            post.seq,
            post.role.name,
            post.phase.name,
            post.round,
            post.modelId,
            post.promptVersion,
            post.checkVersion,
            post.status.name,
            f?.text,
            fields,
            post.discardReason,
            post.rawExcerpt,
            CanonicalJson.write(post.inputRefs),
            post.inputHash,
            post.latencyMs,
            Timestamp.from(post.createdAt),
        )
    }

    override fun insertToolCall(call: MeetingToolCall) {
        jdbc.update(
            """insert into team_meeting_tool_call (id, meeting_id, role, tool, input, result_ids, result_snapshot, failed, called_at, origin)
               values (?, ?, ?, ?, $json, $json, $json, ?, ?, ?)""",
            call.id,
            call.meetingId,
            call.role.name,
            call.tool.name,
            CanonicalJson.write(call.input),
            CanonicalJson.write(call.resultIds),
            call.resultSnapshot?.let { CanonicalJson.write(it) },
            call.failed,
            Timestamp.from(call.calledAt),
            call.origin.name,
        )
    }

    override fun insertPostWithToolRequests(
        post: MeetingPost,
        requests: List<MeetingToolRequest>,
    ) {
        require(requests.all { it.postId == post.id && it.meetingId == post.meetingId }) { "requests of another post" }
        tx.executeWithoutResult {
            insertPost(post)
            requests.forEach { r ->
                jdbc.update(
                    """insert into team_meeting_tool_request (id, meeting_id, post_id, seq, role, tool, market, symbols, tool_call_id, reused,
                           reject_reason, requested_at) values (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)""",
                    r.id,
                    r.meetingId,
                    r.postId,
                    r.seq,
                    r.role.name,
                    r.request.tool.name,
                    r.request.market.name,
                    r.request.symbols.joinToString(",") { it.value },
                    r.toolCallId,
                    r.reused,
                    r.rejection?.name,
                    Timestamp.from(r.requestedAt),
                )
            }
        }
    }

    override fun insertDecision(decision: TeamDecision) {
        tx.executeWithoutResult {
            jdbc.update(
                """insert into team_decision (id, meeting_id, market, model_id, prompt_version, status, discard_reason, budget_exceeded,
                       valid_until, payload, input_refs, raw_excerpt, input_hash, latency_ms, created_at)
                   values (?, ?, ?, ?, ?, ?, ?, ?, ?, $json, $json, ?, ?, ?, ?)""",
                decision.id,
                decision.meetingId,
                decision.market.name,
                decision.modelId,
                decision.promptVersion,
                decision.status.name,
                decision.discardReason,
                decision.budgetExceeded,
                Timestamp.from(decision.validUntil),
                CanonicalJson.write(decision.payload),
                CanonicalJson.write(decision.inputRefs),
                decision.rawExcerpt,
                decision.inputHash,
                decision.latencyMs,
                Timestamp.from(decision.createdAt),
            )
            decision.items.forEachIndexed { i, item ->
                jdbc.update(
                    """insert into team_decision_item (decision_id, seq, market, symbol, action, target_weight, stop_price, target_price,
                           holding_days, reason_codes, supporters, opposers) values (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)""",
                    decision.id,
                    i + 1,
                    item.market.name,
                    item.symbol.value,
                    item.action.name,
                    item.targetWeight,
                    item.stopPrice,
                    item.targetPrice,
                    item.holdingDays,
                    item.reasonCodes.joinToString(",") { it.name },
                    item.supporters.joinToString(",") { it.name },
                    item.opposers.joinToString(",") { it.name },
                )
            }
        }
    }

    override fun insertEnd(end: TeamMeetingEnd) {
        jdbc.update(
            """insert into team_meeting_end (meeting_id, ended_at, end_reason, rounds, llm_calls, budget_exceeded, agenda)
               values (?, ?, ?, ?, ?, ?, ?)""",
            end.meetingId,
            Timestamp.from(end.endedAt),
            end.reason.name,
            end.rounds,
            end.llmCalls,
            end.budgetExceeded,
            end.agenda.joinToString(",") { it.value },
        )
    }

    override fun held(
        market: Market,
        sessionDate: LocalDate,
        slot: MeetingSlot,
    ): Boolean =
        (
            jdbc.queryForObject(
                "select count(*) from team_meeting where market = ? and session_date = ? and slot = ?",
                Int::class.java,
                market.name,
                Date.valueOf(sessionDate),
                slot.name,
            ) ?: 0
        ) > 0

    private companion object {
        const val CHUNK = 500
    }
}
