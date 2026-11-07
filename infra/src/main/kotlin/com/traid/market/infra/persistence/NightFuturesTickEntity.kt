package com.traid.market.infra.persistence

import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.Id
import jakarta.persistence.Table
import org.springframework.data.jpa.repository.JpaRepository
import java.math.BigDecimal
import java.time.Instant

@Entity
@Table(name = "night_futures_tick")
class NightFuturesTickEntity(
    @Id
    @Column(name = "contract_code")
    var contractCode: String,
    var price: BigDecimal,
    @Column(name = "change")
    var change: BigDecimal,
    @Column(name = "change_rate")
    var changeRate: BigDecimal,
    @Column(name = "traded_at")
    var tradedAt: Instant,
    @Column(name = "received_at")
    var receivedAt: Instant,
)

interface NightFuturesTickJpaRepository : JpaRepository<NightFuturesTickEntity, String> {
    fun findFirstByOrderByReceivedAtDesc(): NightFuturesTickEntity?
}
