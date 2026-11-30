package com.traid.trading.command.domain.entity

import com.traid.trading.command.domain.vo.KillLevel
import java.time.Instant

data class KillSwitchState(
    val level: KillLevel = KillLevel.NONE,
    val reason: String? = null,
    val since: Instant? = null,
    val source: String? = null,
) {
    constructor(stopped: Boolean, reason: String? = null, since: Instant? = null, source: String? = null) :
        this(if (stopped) KillLevel.HALT else KillLevel.NONE, reason, since, source)

    val stopped: Boolean get() = level != KillLevel.NONE
}
