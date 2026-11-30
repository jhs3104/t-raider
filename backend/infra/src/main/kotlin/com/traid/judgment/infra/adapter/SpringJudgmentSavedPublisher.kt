package com.traid.judgment.infra.adapter

import com.traid.judgment.command.application.JudgmentSavedPublisher
import com.traid.judgment.query.JudgmentSaved
import org.springframework.context.ApplicationEventPublisher

class SpringJudgmentSavedPublisher(
    private val events: ApplicationEventPublisher,
) : JudgmentSavedPublisher {
    override fun publish(event: JudgmentSaved) = events.publishEvent(event)
}
