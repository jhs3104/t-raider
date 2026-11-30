package com.traid.support.http

import org.springframework.http.client.JdkClientHttpRequestFactory
import org.springframework.web.client.RestClient
import tools.jackson.databind.json.JsonMapper
import java.net.http.HttpClient
import java.time.Duration

object HttpClients {
    val TIMEOUT: Duration = Duration.ofSeconds(10)

    val json: JsonMapper = JsonMapper.builder().build()

    fun restClient(
        baseUrl: String? = null,
        readTimeout: Duration = TIMEOUT,
    ): RestClient {
        val factory = JdkClientHttpRequestFactory(HttpClient.newBuilder().connectTimeout(TIMEOUT).build())
        factory.setReadTimeout(readTimeout)
        val builder = RestClient.builder().requestFactory(factory)
        if (baseUrl != null) builder.baseUrl(baseUrl.trimEnd('/'))
        return builder.build()
    }
}
