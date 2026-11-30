package com.traid.engine

import com.traid.support.config.ClockConfig
import com.traid.support.config.TraidProperties
import com.traid.support.toss.TossConfig
import com.traid.support.toss.TossCredentialConfig
import com.traid.trading.infra.config.TradingPersistenceConfig
import org.springframework.boot.autoconfigure.SpringBootApplication
import org.springframework.boot.context.properties.EnableConfigurationProperties
import org.springframework.boot.runApplication
import org.springframework.context.annotation.Import

/** ADR-0018: app과 별도 프로그램이다. app의 수집기, 판정기, 스케줄러, 웹은 올리지 않는다. */
@SpringBootApplication(scanBasePackages = ["com.traid.engine"])
@EnableConfigurationProperties(TraidProperties::class)
@Import(ClockConfig::class, TossConfig::class, TossCredentialConfig::class, TradingPersistenceConfig::class)
class EngineApplication

fun main(args: Array<String>) {
    runApplication<EngineApplication>(*args)
}
