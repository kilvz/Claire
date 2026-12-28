package com.wangzan101.mika.core.safety.gate

import org.junit.Assert.assertEquals
import org.junit.Test

/** Currencies are recognized by the Unicode currency symbol category rather than listed one by one: the payment gate, amount review, and verification all share this single place. */
class CurrencyMarksTest {
    private fun amounts(text: String) = CurrencyMarks.AMOUNT.findAll(text).map(CurrencyMarks::value).toList()

    @Test fun anyCurrencySymbolBeforeOrAfterTheNumberCounts() {
        for (symbol in listOf("¥", "￥", "$", "＄", "€", "£", "₩", "₹", "₽", "฿")) {
            assertEquals(symbol, listOf("39.90"), amounts("合计 $symbol 39.90"))
            assertEquals(symbol, listOf("25"), amounts("Total 25 $symbol"))
        }
        assertEquals(listOf("35"), amounts("共 35 元"))
    }

    @Test fun numbersWithoutCurrencyAreNotAmounts() {
        assertEquals(emptyList<String>(), amounts("已售25件 满25减3 TOP 100"))
    }

    @Test fun symbolBelongsToTheNumberThatFollowsIt() {
        assertEquals(listOf("25"), amounts("×3 ¥25"))
        assertEquals(listOf("25", "30"), amounts("¥25 ¥30"))
    }
}
