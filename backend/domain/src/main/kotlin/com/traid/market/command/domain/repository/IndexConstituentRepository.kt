package com.traid.market.command.domain.repository

import com.traid.market.command.domain.vo.HeatmapIndex
import com.traid.market.command.domain.vo.IndexConstituents

interface IndexConstituentRepository {
    /** 그 지수의 구성 종목을 통째로 바꾼다. */
    fun replace(constituents: IndexConstituents)

    fun count(index: HeatmapIndex): Int
}
