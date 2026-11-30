package com.traid.market.command.application

import com.traid.market.command.domain.vo.GlobalIndicatorId
import com.traid.market.command.domain.vo.GlobalIndicatorSnapshot

interface GlobalIndicatorProvider {
    fun supports(id: GlobalIndicatorId): Boolean

    fun snapshot(id: GlobalIndicatorId): GlobalIndicatorSnapshot
}
