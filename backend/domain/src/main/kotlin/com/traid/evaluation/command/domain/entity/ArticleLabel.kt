package com.traid.evaluation.command.domain.entity

import com.traid.evaluation.command.domain.vo.LabelTarget
import com.traid.evaluation.command.domain.vo.LabelValue
import java.time.Instant
import java.util.UUID

/**
 * 정답 표시. (기사, 대상)마다 현재 값 하나만 둔다. 고치면 값과 labeledAt이 바뀌고 revision이 오른다.
 * 모델 판정과 달리 사람이 정한 사실이라 고칠 수 있다.
 */
class ArticleLabel(
    val articleId: UUID,
    val target: LabelTarget,
    label: LabelValue,
    labeledAt: Instant,
    note: String? = null,
    revision: Int = 1,
) {
    var label: LabelValue = label
        private set
    var labeledAt: Instant = labeledAt
        private set
    var note: String? = note?.trim()?.ifEmpty { null }
        private set
    var revision: Int = revision
        private set

    init {
        require(revision >= 1) { "revision must be >= 1" }
        require((this.note?.length ?: 0) <= NOTE_MAX) { "note too long" }
    }

    fun relabel(
        label: LabelValue,
        at: Instant,
        note: String? = this.note,
    ) {
        val cleaned = note?.trim()?.ifEmpty { null }
        require((cleaned?.length ?: 0) <= NOTE_MAX) { "note too long" }
        this.label = label
        this.labeledAt = at
        this.note = cleaned
        this.revision += 1
    }

    companion object {
        const val NOTE_MAX = 500
    }
}
