package com.traid.news.command.application

import com.traid.news.command.domain.vo.CollectionTarget

fun interface CollectionTargetProvider {
    fun targets(): List<CollectionTarget>
}
