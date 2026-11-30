package com.traid.account.api.dto

import com.traid.account.query.DrawingPointView
import java.time.Instant

// 화면(web)이 그대로 쓰는 JSON 모양. 필드 이름을 바꾸면 화면이 깨진다.

data class DrawingRequest(
    val interval: String? = null,
    val kind: String? = null,
    val price: Double? = null,
    val from: DrawingPointView? = null,
    val to: DrawingPointView? = null,
)

data class WatchlistItemDto(
    val symbol: String,
    val market: String,
    val name: String,
    val addedAt: Instant,
)

data class WatchlistRequest(
    val symbol: String?,
    val market: String?,
    val name: String?,
)
