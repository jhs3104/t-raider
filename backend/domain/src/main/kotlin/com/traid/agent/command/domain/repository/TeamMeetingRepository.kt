package com.traid.agent.command.domain.repository

import com.traid.agent.command.domain.entity.MeetingPost
import com.traid.agent.command.domain.entity.MeetingToolCall
import com.traid.agent.command.domain.entity.TeamDecision
import com.traid.agent.command.domain.entity.TeamMeeting
import com.traid.agent.command.domain.entity.TeamMeetingEnd
import com.traid.agent.command.domain.vo.MeetingSlot
import com.traid.common.Market
import java.time.LocalDate

/** 회의 기록(ADR-0037 8절). 넣기만 한다. 고치는 메서드는 없다. */
interface TeamMeetingRepository {
    fun insertMeeting(meeting: TeamMeeting)

    fun insertPost(post: MeetingPost)

    fun insertToolCall(call: MeetingToolCall)

    /** 결정과 그 줄들을 한 트랜잭션으로 넣는다. */
    fun insertDecision(decision: TeamDecision)

    fun insertEnd(end: TeamMeetingEnd)

    fun held(
        market: Market,
        sessionDate: LocalDate,
        slot: MeetingSlot,
    ): Boolean
}
