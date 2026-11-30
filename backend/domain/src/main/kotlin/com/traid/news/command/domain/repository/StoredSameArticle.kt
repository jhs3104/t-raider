package com.traid.news.command.domain.repository

import com.traid.news.command.domain.service.SameArticleService
import com.traid.news.command.domain.vo.SameArticleKey
import java.time.Instant
import java.util.UUID

/** 이미 저장된 같은 기사의 후보 한 줄. 저장소가 키로 찾아 돌려주고, 붙일 기사는 [SameArticleService.pickStored]가 고른다. */
data class StoredSameArticle(
    val id: UUID,
    val key: SameArticleKey,
    val collectedAt: Instant,
)
