package com.traid.account.command.application

import com.traid.account.query.HoldingView

interface HoldingsSource {
    fun holdings(): List<HoldingView>
}
