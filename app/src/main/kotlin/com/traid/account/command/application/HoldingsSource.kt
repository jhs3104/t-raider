package com.traid.account.command.application

import com.traid.account.query.HoldingView

/** 보유 종목을 가져오는 포트. 꺼져 있으면(enabled=false) 빈 목록을 낸다. */
interface HoldingsSource {
    val enabled: Boolean

    fun holdings(): List<HoldingView>
}
