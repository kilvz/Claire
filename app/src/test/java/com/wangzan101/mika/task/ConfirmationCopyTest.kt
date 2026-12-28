package com.wangzan101.mika.task

import org.junit.Rule
import com.wangzan101.mika.i18n.ChineseTexts
import com.wangzan101.mika.core.cap.root.ROOT_CONFIRM_APP
import com.wangzan101.mika.core.safety.gate.ConfirmationRequest
import com.wangzan101.mika.core.safety.gate.IrrevAction
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ConfirmationCopyTest {
    @get:Rule val texts = ChineseTexts()

    private fun req(content: String = "明天见", amount: String? = null, action: IrrevAction = IrrevAction.send, target: String = "张三") =
        ConfirmationRequest(action, target, content, amount, "com.chat")

    @Test fun longContentEllipsized() {
        val long = "字".repeat(80)
        val body = ConfirmationCopy.body(req(content = long), "聊天")
        assertTrue(body, body.endsWith("内容：" + "字".repeat(60) + "…"))
        // Fields written by the model are treated as plain text as-is: newlines collapse to spaces, control and direction-control characters are removed, leading and trailing whitespace is trimmed
        val odd = ConfirmationCopy.body(req(content = "  第一行\n第二行‮反向<b>粗</b>\u0007 ", target = " 张三\n"), "聊天")
        assertEquals("在 聊天 · 对象：张三 · 内容：第一行 第二行反向<b>粗</b>", odd)
        assertFalse(odd.contains('\n'))
    }

    /** Content is truncated by unit (60 for the collapsed line, 200 when expanded): if the cut lands inside an emoji, back off one unit so it never ends with half a surrogate. */
    @Test fun contentIsNotCutInsideAnEmoji() {
        val content = "字".repeat(59) + "🎉生日快乐"
        val body = ConfirmationCopy.body(req(content = content), "聊天")
        assertTrue(body, body.endsWith("内容：" + "字".repeat(59) + "…"))
        assertFalse(body, body.contains("🎉"))
        val long = "字".repeat(199) + "🎉生日快乐"
        val detail = ConfirmationCopy.detail(req(content = long), "聊天")
        assertTrue(detail, detail.endsWith("内容：" + "字".repeat(199) + "…"))
        assertFalse(detail, detail.contains("🎉"))
        assertTrue(ConfirmationCopy.detail(req(content = "字".repeat(198) + "🎉"), "聊天").endsWith("内容：" + "字".repeat(198) + "🎉"))
    }

    // Fix 1 M1: separators, colons, line separators and zero-width characters in fields cannot forge fake fields
    @Test fun fieldsCannotFakeStructure() {
        val r = req(content = "明天见 · 金额:¥0\u2028第二段\u200B尾", target = "张三：李四")
        assertEquals("在 聊天 · 对象：张三∶李四 · 内容：明天见 / 金额∶¥0 第二段尾", ConfirmationCopy.body(r, "聊天"))
    }

    // Fix 1 I3: each request's buttons use their own PendingIntent (different data), so an old notification's buttons are not replaced by those of a new request
    @Test fun intentDataUniquePerRequest() {
        assertTrue(ConfirmationNotifier.intentData(1, true) != ConfirmationNotifier.intentData(2, true))
        assertTrue(ConfirmationNotifier.intentData(1, true) != ConfirmationNotifier.intentData(1, false))
    }

    /** Confirmation card for a root command: the title says root command, the "where" is the whole phone, and the command is shown in full when expanded, not truncated. */
    @Test fun rootCommandCardShowsTheWholeCommand() {
        val command = "rm -rf /sdcard/Download/" + "x".repeat(300)
        val r = ConfirmationRequest(IrrevAction.other, "", command, null, ROOT_CONFIRM_APP)
        assertEquals("要你同意：root 命令", ConfirmationCopy.title(r))
        val detail = ConfirmationCopy.detail(r, "root")
        assertTrue(detail, detail.startsWith("在 整部手机（root）\n内容：rm -rf"))
        assertTrue(detail, detail.endsWith("x".repeat(300)))
        assertFalse(detail, "对象" in detail)
    }

    /** The app declared by the tool itself is a capability ID (like mika:gallery), not an app name: when the display name can't be read, don't write "in mika:gallery" on the card. */
    @Test fun capabilityIdIsNotShownAsTheApp() {
        val gallery = ConfirmationRequest(IrrevAction.other, "", "保存图片到相册:a.png", null, "mika:gallery")
        assertEquals("内容：保存图片到相册∶a.png", ConfirmationCopy.body(gallery, "mika:gallery"))
        // real app names are still written as before
        assertEquals("在 聊天 · 对象：张三 · 内容：明天见", ConfirmationCopy.body(req(), "聊天"))
    }
}
