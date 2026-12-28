package com.wangzan101.mika.core.model

/**
 *Cut to at most [max] units according to UTF-16, without cutting a character in half: emoji and other supplementary characters are a pair of proxies, occupying two units, and back one space when the cut point falls in the middle -—
 *When half of the proxy sends a request and is encoded into UTF-8 before placing the order, it is `3F`. All the model and users see are question marks. If it is returned, it will be empty ([max] is 1, and the beginning is emoji). It will not be returned.。
 */
fun String.takeWhole(max: Int): String = substring(0, wholeEnd(0, max))

/**The end point of at most [max] cells (exclusively) starting from [from]; backing off one space when the cut point falls between a pair of agents (see [takeWhole]).*/
fun String.wholeEnd(from: Int, max: Int): Int {
    val end = from + max.coerceIn(0, (length - from).coerceAtLeast(0))
    return if (end - 1 > from && end < length && this[end - 1].isHighSurrogate() && this[end].isLowSurrogate()) end - 1 else end
}

/** 取末尾至多 [max] 个 UTF-16 单元,起点落在一对代理中间时进一格(与 [takeWhole] 对称)。 */
fun String.takeLastWhole(max: Int): String {
    val start = length - max.coerceIn(0, length)
    val whole = if (start in 1 until length && this[start].isLowSurrogate() && this[start - 1].isHighSurrogate()) start + 1 else start
    return substring(whole)
}

/**
 * 开头的一个字,整个取:emoji(一对代理)、带组合记号或变体的字不拆开。取首字当头像、缩写时用它——
 * [takeWhole] 在上限为 1、开头就是 emoji 时不退格,给出来的是半个字符。空串为空。
 */
fun String.firstWhole(): String {
    if (isEmpty()) return ""
    val chars = java.text.BreakIterator.getCharacterInstance()
    chars.setText(this)
    val end = chars.next()
    return substring(0, if (end == java.text.BreakIterator.DONE) length else end)
}
