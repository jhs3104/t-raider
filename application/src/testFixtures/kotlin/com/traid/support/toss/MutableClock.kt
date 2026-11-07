package com.traid.support.toss

import java.time.Clock
import java.time.Instant
import java.time.ZoneId

class MutableClock(
    var now: Instant,
) : Clock() {
    override fun getZone(): ZoneId = ZoneId.of("UTC")

    override fun withZone(zone: ZoneId): Clock = this

    override fun instant(): Instant = now
}
