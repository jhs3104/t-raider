package com.traid.news.command.domain.entity

import com.traid.news.command.domain.vo.ExternalKey
import com.traid.news.command.domain.vo.SourceType
import java.time.Instant
import java.util.UUID

/**
 * 같은 기사의 다른 출처(ADR-0025). 다른 출처에서 온 같은 기사를 한 줄로 합칠 때 대표가 아닌 사본의 외부 키를 기억한다.
 * 다음 수집에서 이 키는 이미 있는 것으로 본다. 기사 줄과 따로 저장하고 기사 줄은 바꾸지 않는다.
 */
data class ArticleAlias(
    val externalKey: ExternalKey,
    val sourceType: SourceType,
    val url: String,
    /** 이 사본이 합쳐진 기사 줄. */
    val articleId: UUID,
    /** 이 사본을 받아 기억한 시각. */
    val collectedAt: Instant,
)
