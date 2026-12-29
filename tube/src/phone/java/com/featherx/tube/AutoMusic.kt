package com.featherx.tube

import android.content.Context
import androidx.media3.common.MediaItem

/** 깃털뮤직 오토 목록 자리 — 깃털 튜브·카튜브에는 없음 (재생 서비스가 같은 코드라 이름만 맞춤) */
object AutoMusic {
    class Page(val items: List<MediaItem>, val lists: Map<String, List<Vid>> = emptyMap())

    fun init(c: Context) {}

    fun root(): List<MediaItem> = emptyList()

    fun children(parentId: String, audioOnly: Boolean): Page? = null

    fun dump(audioOnly: Boolean = true) {}

    const val MODE = "mode:kids"
    const val ONAIR = "m_onair"

    @Volatile var rootLimit = 4

    fun setKids(on: Boolean) {}

    fun startList(): List<Vid> = emptyList()

    fun modeButton(): androidx.media3.session.CommandButton? = null

    fun carButtons(): List<androidx.media3.session.CommandButton> = emptyList()

    fun carSig(): String = ""

    const val CAR_PL = "pcar"
    const val CAR_PL_NAME = ""
}
