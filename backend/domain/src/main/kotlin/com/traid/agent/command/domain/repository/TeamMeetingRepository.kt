package com.traid.agent.command.domain.repository

import com.traid.agent.command.domain.entity.MeetingPost
import com.traid.agent.command.domain.entity.MeetingToolCall
import com.traid.agent.command.domain.entity.MeetingToolRequest
import com.traid.agent.command.domain.entity.SkippedMeetingTrigger
import com.traid.agent.command.domain.entity.TeamDecision
import com.traid.agent.command.domain.entity.TeamMeeting
import com.traid.agent.command.domain.entity.TeamMeetingEnd
import com.traid.agent.command.domain.vo.EventMeetingHistory
import com.traid.agent.command.domain.vo.MeetingSlot
import com.traid.common.Market
import java.time.Instant
import java.time.LocalDate

/** 회의 기록(ADR-0037 8절). 넣기만 한다. 고치는 메서드는 없다. */
interface TeamMeetingRepository {
    /** 사건 회의면 회의와 그 사건들을 한 트랜잭션으로 넣는다. */
    fun insertMeeting(meeting: TeamMeeting)

    /** 회의를 열지 못한 사건(ADR-0038 3절). */
    fun insertSkippedTriggers(skipped: List<SkippedMeetingTrigger>)

    /** 이미 기록한(회의를 열었거나 열지 못한) 사건 입력 ID. */
    fun recordedTriggerRefs(
        market: Market,
        inputRefs: Collection<String>,
    ): Set<String>

    /**
     * [sessionDate]의 회의로 본다: 하루 횟수는 사건 회의를 세고, 간격과 쉬는 시간은 [since] 뒤에 시작한 회의(정해진 회의 포함)로 본다.
     * 정규장은 매매일을 넘지 않아서 앞 매매일의 회의는 간격과 쉬는 시간에 들지 않는다.
     */
    fun eventHistory(
        market: Market,
        sessionDate: LocalDate,
        since: Instant,
    ): EventMeetingHistory

    fun insertPost(post: MeetingPost)

    fun insertToolCall(call: MeetingToolCall)

    /**
     * 글과 그 글의 도구 요청들을 한 트랜잭션으로 넣는다(ADR-0039 4절). 하나라도 실패하면 글도 남지 않는다.
     * 요청이 가리키는 도구 호출은 먼저 넣은 것이어야 한다.
     */
    fun insertPostWithToolRequests(
        post: MeetingPost,
        requests: List<MeetingToolRequest>,
    )

    /** 결정과 그 줄들을 한 트랜잭션으로 넣는다. */
    fun insertDecision(decision: TeamDecision)

    fun insertEnd(end: TeamMeetingEnd)

    fun held(
        market: Market,
        sessionDate: LocalDate,
        slot: MeetingSlot,
    ): Boolean
}
