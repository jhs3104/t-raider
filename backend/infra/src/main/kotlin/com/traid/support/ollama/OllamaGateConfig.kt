package com.traid.support.ollama

import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import java.time.Clock

@Configuration
class OllamaGateConfig {
    @Bean
    fun localLlmGate(clock: Clock) = LocalLlmGate(clock)
}
