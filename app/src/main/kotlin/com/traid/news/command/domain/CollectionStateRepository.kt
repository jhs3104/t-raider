package com.traid.news.command.domain

import java.time.Instant

interface CollectionStateRepository {
    fun cursor(s: SourceType): CollectionCursor?

    fun saveCursor(c: CollectionCursor)

    fun saveGap(g: CollectionGap)

    /** 처음 호출한 시각을 저장해 두고 그 값을 계속 돌려준다. */
    fun operationStartedAt(): Instant
}
