package com.traid.market.command.application

import com.traid.market.command.domain.vo.GlobalIndicatorId
import com.traid.market.command.domain.vo.GlobalIndicatorSnapshot

interface GlobalIndicatorProvider {
    fun supports(id: GlobalIndicatorId): Boolean

    /** 출처가 꺼져 있으면 unconfigured 스냅샷을 돌려주고, 조회에 실패하면 예외를 던진다. 보드가 잡아서 값 없는 카드로 바꾼다. */
    fun snapshot(id: GlobalIndicatorId): GlobalIndicatorSnapshot
}
