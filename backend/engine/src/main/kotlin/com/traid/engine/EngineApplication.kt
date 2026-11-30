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

/**
 * 매매 엔진 진입점. app과 별도 프로그램이다.
 * 컴포넌트 스캔은 이 패키지(com.traid.engine)로만 한정하고, 필요한 설정만 골라서 올린다:
 * 시계, 설정 값, 토스 클라이언트, trading 저장소. app의 수집기, 판정기, 스케줄러, 웹은 올라오지 않는다.
 */
@SpringBootApplication(scanBasePackages = ["com.traid.engine"])
@EnableConfigurationProperties(TraidProperties::class)
@Import(ClockConfig::class, TossConfig::class, TossCredentialConfig::class, TradingPersistenceConfig::class)
class EngineApplication

fun main(args: Array<String>) {
    runApplication<EngineApplication>(*args)
}
