package com.traid.account.command.domain.repository

import com.traid.common.Instrument

fun interface IndexMembers {
    fun members(): List<Instrument>
}
