package com.wangzan101.mika.chat.ui

import com.wangzan101.mika.R
import com.wangzan101.mika.i18n.tr
import com.wangzan101.mika.i18n.uiLocale
import com.wangzan101.mika.core.model.usage.TaskCost
import java.math.RoundingMode
import java.text.NumberFormat
import java.util.Currency
import com.wangzan101.mika.settings.ui.UsageCopy

/** Token usage on the chat page: the row at the end of each turn shows that turn's usage. */
object ChatTokensCopy {
    /** An amount such as "1.2 wan Token", worded exactly as on the Token usage page. */
    fun amount(n: Long): String = "${UsageCopy.tokens(n)} ${UsageCopy.UNIT}"

    /** 「About ¥0.21」; null when the price can't be computed, in which case this item is omitted. */
    fun cost(estimate: TaskCost): String? {
        val min = estimate.min?.toBigDecimalOrNull() ?: return null
        val max = estimate.max?.toBigDecimalOrNull() ?: return null
        val formatter = NumberFormat.getCurrencyInstance(uiLocale()).apply {
            currency = Currency.getInstance(estimate.currency)
            minimumFractionDigits = 2
            maximumFractionDigits = 2
            roundingMode = RoundingMode.HALF_UP
        }
        val lower = formatter.format(min)
        val upper = formatter.format(max)
        val amount = if (lower == upper) lower else "$lower–$upper"
        val result = tr(R.string.chat_task_cost_estimate, amount)
        return if (estimate.partial) tr(R.string.chat_task_cost_partial, result) else result
    }
}
