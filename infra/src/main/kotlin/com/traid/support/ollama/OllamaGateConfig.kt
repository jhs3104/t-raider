package com.traid.support.ollama

import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import java.time.Clock

/** 로컬 LLM 호출이 모두 지나는 문 하나(ADR-0021 12절). 판정·테마·정세·차트 판정·에이전트가 같은 문을 쓴다. */
@Configuration
class OllamaGateConfig {
    @Bean
    fun localLlmGate(clock: Clock) = LocalLlmGate(clock)
}
