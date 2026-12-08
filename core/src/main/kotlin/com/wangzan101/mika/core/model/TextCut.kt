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
