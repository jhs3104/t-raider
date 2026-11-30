package com.traid.market.command.domain.repository

import com.traid.market.command.domain.vo.HeatmapIndex
import com.traid.market.command.domain.vo.IndexConstituents

interface IndexConstituentRepository {
    fun replace(constituents: IndexConstituents)

    fun count(index: HeatmapIndex): Int
}
