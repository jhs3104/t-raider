package com.traid.agent.infra.persistence

import com.traid.agent.command.domain.entity.MeetingPost
import com.traid.agent.command.domain.entity.MeetingToolCall
import com.traid.agent.command.domain.entity.TeamDecision
import com.traid.agent.command.domain.entity.TeamMeeting
import com.traid.agent.command.domain.entity.TeamMeetingEnd
import com.traid.agent.command.domain.repository.TeamMeetingRepository
import com.traid.agent.command.domain.vo.MeetingSlot
import com.traid.agent.command.domain.vo.TeamPrompts
import com.traid.common.CanonicalJson
import com.traid.common.Market
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.support.TransactionTemplate
import java.sql.Date
import java.sql.Timestamp
import java.time.LocalDate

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
        jdbc.update(
            """insert into team_meeting (id, market, session_date, slot, model_id, max_rounds, max_calls, max_duration_seconds,
                   agenda_pool, started_at) values (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)""",
            meeting.id,
            meeting.market.name,
            Date.valueOf(meeting.sessionDate),
            meeting.slot.name,
            meeting.modelId,
            meeting.budget.maxRounds,
            meeting.budget.maxCalls,
            meeting.budget.maxDuration
                .toSeconds()
                .toInt(),
            meeting.agendaPool.joinToString(",") { it.value },
            Timestamp.from(meeting.startedAt),
        )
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
            """insert into team_meeting_tool_call (id, meeting_id, role, tool, input, result_ids, result_snapshot, failed, called_at)
               values (?, ?, ?, ?, $json, $json, $json, ?, ?)""",
            call.id,
            call.meetingId,
            call.role.name,
            call.tool.name,
            CanonicalJson.write(call.input),
            CanonicalJson.write(call.resultIds),
            call.resultSnapshot?.let { CanonicalJson.write(it) },
            call.failed,
            Timestamp.from(call.calledAt),
        )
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
}
