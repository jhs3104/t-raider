package com.traid.news.infra

import com.traid.common.Market
import com.traid.common.Symbol
import com.traid.news.command.domain.vo.CollectionTarget
import com.traid.news.command.domain.vo.TargetPriority
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer

fun fixture(path: String): String =
    object {}
        .javaClass.classLoader
        .getResource("fixtures/$path")!!
        .readText()

fun MockWebServer.baseUrl(): String = url("/").toString().trimEnd('/')

fun jsonResponse(body: String): MockResponse = MockResponse().setHeader("Content-Type", "application/json").setBody(body)

fun target(
    query: String,
    symbol: String?,
    market: Market?,
    priority: TargetPriority = TargetPriority.HOLDING,
) = CollectionTarget(query, symbol?.let(::Symbol), market, priority)
