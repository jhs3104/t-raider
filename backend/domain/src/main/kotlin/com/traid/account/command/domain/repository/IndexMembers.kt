package com.traid.account.command.domain.repository

import com.traid.common.Instrument

/** 지수 구성 종목(코스피200, 나스닥100). 사용자가 채운 파일에서 온다. */
fun interface IndexMembers {
    fun members(): List<Instrument>
}
