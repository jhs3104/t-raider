package com.traid.judgment.infra.adapter

import com.traid.judgment.command.application.JudgmentSavedPublisher
import com.traid.judgment.query.JudgmentSaved
import org.springframework.context.ApplicationEventPublisher

/** 판정 저장 알림을 같은 프로세스 안의 Spring 애플리케이션 이벤트로 낸다 (ADR-0021 8절). */
class SpringJudgmentSavedPublisher(
    private val events: ApplicationEventPublisher,
) : JudgmentSavedPublisher {
    override fun publish(event: JudgmentSaved) = events.publishEvent(event)
}
