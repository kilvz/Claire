package com.wangzan101.mika.core.miniapp

/**
 *One thing Claire did using a small application during a conversation. The conversation page is drawn below the answer (design draft §8.4)：
 *If [batch] is null, it means that this small application has been saved (it has been built or modified, and it is drawn as a small application card). If it is not null, it means that a batch has been written into it (it is drawn as "recorded in <name> · Cancel")。
 *[name] is the current name (the mini application was later renamed or deleted, but the record is still the current name). Only show the interface, do not feed the upper part of the model。
 */
@kotlinx.serialization.Serializable
data class MiniAppMark(val id: String, val name: String, val batch: Long? = null)
