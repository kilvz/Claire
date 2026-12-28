package com.wangzan101.mika.ui.terminal

import android.text.InputType
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TerminalKeysTest {
    @Test fun modifierTapAndLongPressTransitions() {
        var mods = TerminalModifiers()
        mods = mods.tapCtrl()
        assertEquals(ModifierState.OneShot, mods.ctrl)
        assertEquals(ModifierState.Off, mods.alt)

        mods = mods.tapCtrl()
        assertEquals(ModifierState.Off, mods.ctrl)

        mods = mods.longPressCtrl()
        assertEquals(ModifierState.Locked, mods.ctrl)
        mods = mods.tapCtrl()
        assertEquals(ModifierState.Off, mods.ctrl)

        // OneShot long press escalates to locked, and Ctrl and Alt can be held independently at the same time
        mods = mods.tapCtrl().longPressCtrl().longPressAlt()
        assertEquals(ModifierState.Locked, mods.ctrl)
        assertEquals(ModifierState.Locked, mods.alt)
        mods = mods.longPressAlt()
        assertEquals(ModifierState.Locked, mods.ctrl)
        assertEquals(ModifierState.Off, mods.alt)
    }

    @Test fun plainKeyMappingsMatchXtermSequences() {
        assertArrayEquals(byteArrayOf(0x1B), TerminalKeyMapper.encodeKey(TerminalKey.Esc).bytes)
        assertArrayEquals(byteArrayOf(0x09), TerminalKeyMapper.encodeKey(TerminalKey.Tab).bytes)
        assertArrayEquals("\u001b[H".toByteArray(), TerminalKeyMapper.encodeKey(TerminalKey.Home).bytes)
        assertArrayEquals("\u001b[F".toByteArray(), TerminalKeyMapper.encodeKey(TerminalKey.End).bytes)
        assertArrayEquals("\u001b[A".toByteArray(), TerminalKeyMapper.encodeKey(TerminalKey.Up).bytes)
        assertArrayEquals("\u001b[B".toByteArray(), TerminalKeyMapper.encodeKey(TerminalKey.Down).bytes)
        assertArrayEquals("\u001b[C".toByteArray(), TerminalKeyMapper.encodeKey(TerminalKey.Right).bytes)
        assertArrayEquals("\u001b[D".toByteArray(), TerminalKeyMapper.encodeKey(TerminalKey.Left).bytes)
        assertArrayEquals("\u001b[5~".toByteArray(), TerminalKeyMapper.encodeKey(TerminalKey.PgUp).bytes)
        assertArrayEquals("\u001b[6~".toByteArray(), TerminalKeyMapper.encodeKey(TerminalKey.PgDn).bytes)
        assertArrayEquals("\u001b[2~".toByteArray(), TerminalKeyMapper.encodeKey(TerminalKey.Ins).bytes)
        assertArrayEquals("\u001b[3~".toByteArray(), TerminalKeyMapper.encodeKey(TerminalKey.Del).bytes)
        assertArrayEquals(byteArrayOf(0x7F), TerminalKeyMapper.encodeKey(TerminalKey.Backspace).bytes)
        assertArrayEquals(byteArrayOf(0x0D), TerminalKeyMapper.encodeKey(TerminalKey.Enter).bytes)
    }

    @Test fun modifiedNavigationAndEditingKeys() {
        val ctrlOnce = TerminalModifiers(ctrl = ModifierState.OneShot)
        val ctrlLeft = TerminalKeyMapper.encodeKey(TerminalKey.Left, ctrlOnce)
        assertArrayEquals("\u001b[1;5D".toByteArray(), ctrlLeft.bytes)
        assertEquals(TerminalModifiers(), ctrlLeft.modifiers)

        val altOnce = TerminalModifiers(alt = ModifierState.OneShot)
        assertArrayEquals("\u001b[1;3C".toByteArray(), TerminalKeyMapper.encodeKey(TerminalKey.Right, altOnce).bytes)
        assertArrayEquals(byteArrayOf(0x1B, 0x7F), TerminalKeyMapper.encodeKey(TerminalKey.Backspace, altOnce).bytes)
        assertArrayEquals(byteArrayOf(0x1B, 0x0D), TerminalKeyMapper.encodeKey(TerminalKey.Enter, altOnce).bytes)
        assertArrayEquals(byteArrayOf(0x1B, 0x1B), TerminalKeyMapper.encodeKey(TerminalKey.Esc, altOnce).bytes)
        assertArrayEquals(byteArrayOf(0x1B, 0x09), TerminalKeyMapper.encodeKey(TerminalKey.Tab, altOnce).bytes)

        val ctrlBs = TerminalKeyMapper.encodeKey(TerminalKey.Backspace, ctrlOnce)
        assertArrayEquals(byteArrayOf(0x08), ctrlBs.bytes)

        val both = TerminalModifiers(ctrl = ModifierState.Locked, alt = ModifierState.OneShot)
        val ctrlAltUp = TerminalKeyMapper.encodeKey(TerminalKey.Up, both)
        assertArrayEquals("\u001b[1;7A".toByteArray(), ctrlAltUp.bytes)
        assertEquals(TerminalModifiers(ctrl = ModifierState.Locked, alt = ModifierState.Off), ctrlAltUp.modifiers)

        assertArrayEquals("\u001b[3;7~".toByteArray(), TerminalKeyMapper.encodeKey(TerminalKey.Del, both).bytes)
        assertArrayEquals(byteArrayOf(0x1B, 0x08), TerminalKeyMapper.encodeKey(TerminalKey.Backspace, both).bytes)
    }

    @Test fun oneTapCombosSendExpectedControlBytes() {
        val expected = mapOf(
            TerminalCombo.CtrlC to 0x03,
            TerminalCombo.CtrlD to 0x04,
            TerminalCombo.CtrlZ to 0x1A,
            TerminalCombo.CtrlL to 0x0C,
            TerminalCombo.CtrlR to 0x12,
            TerminalCombo.CtrlU to 0x15,
            TerminalCombo.CtrlW to 0x17,
            TerminalCombo.CtrlA to 0x01,
            TerminalCombo.CtrlE to 0x05,
        )
        expected.forEach { (combo, byte) ->
            val res = TerminalKeyMapper.encodeCombo(combo, TerminalModifiers(ctrl = ModifierState.OneShot, alt = ModifierState.Locked))
            assertArrayEquals(byteArrayOf(byte.toByte()), res.bytes)
            assertEquals(TerminalModifiers(ctrl = ModifierState.Off, alt = ModifierState.Locked), res.modifiers)
        }
    }

    @Test fun ctrlAndAltCombineWithAsciiCharacters() {
        val ctrl = TerminalModifiers(ctrl = ModifierState.OneShot)
        assertArrayEquals(byteArrayOf(0x01), TerminalKeyMapper.encodeChar('a', ctrl).bytes)
        assertArrayEquals(byteArrayOf(0x01), TerminalKeyMapper.encodeChar('A', ctrl).bytes)
        assertArrayEquals(byteArrayOf(0x03), TerminalKeyMapper.encodeChar('c', ctrl).bytes)
        assertArrayEquals(byteArrayOf(0x04), TerminalKeyMapper.encodeChar('d', ctrl).bytes)
        assertArrayEquals(byteArrayOf(0x15), TerminalKeyMapper.encodeChar('u', ctrl).bytes)
        assertArrayEquals(byteArrayOf(0x1A), TerminalKeyMapper.encodeChar('z', ctrl).bytes)
        assertArrayEquals(byteArrayOf(0x00), TerminalKeyMapper.encodeChar(' ', ctrl).bytes)
        assertArrayEquals(byteArrayOf(0x1B), TerminalKeyMapper.encodeChar('[', ctrl).bytes)
        assertArrayEquals(byteArrayOf(0x1C), TerminalKeyMapper.encodeChar('\\', ctrl).bytes)
        assertArrayEquals(byteArrayOf(0x1F), TerminalKeyMapper.encodeChar('/', ctrl).bytes)
        assertArrayEquals(byteArrayOf(0x7F), TerminalKeyMapper.encodeChar('?', ctrl).bytes)

        // ASCII characters without Ctrl control bytes are sent as-is and consume the one-shot state
        val unmapped = TerminalKeyMapper.encodeChar('1', ctrl)
        assertArrayEquals("1".toByteArray(), unmapped.bytes)
        assertEquals(TerminalModifiers(), unmapped.modifiers)

        val alt = TerminalModifiers(alt = ModifierState.OneShot)
        assertArrayEquals(byteArrayOf(0x1B, 'b'.code.toByte()), TerminalKeyMapper.encodeChar('b', alt).bytes)
        assertArrayEquals(byteArrayOf(0x1B, '.'.code.toByte()), TerminalKeyMapper.encodeChar('.', alt).bytes)

        val both = TerminalModifiers(ctrl = ModifierState.OneShot, alt = ModifierState.OneShot)
        val combined = TerminalKeyMapper.encodeChar('a', both)
        assertArrayEquals(byteArrayOf(0x1B, 0x01), combined.bytes)
        assertEquals(TerminalModifiers(), combined.modifiers)
    }

    @Test fun controllerTracksOneShotLockedSimultaneousAndReset() {
        val controller = TerminalModifierController()

        controller.tapCtrl()
        assertArrayEquals(byteArrayOf(0x01), controller.applyWebInput("a".toByteArray(), allowModifiers = true))
        assertEquals(TerminalModifiers(), controller.state.value)
        assertArrayEquals("b".toByteArray(), controller.applyWebInput("b".toByteArray(), allowModifiers = true))

        controller.longPressCtrl()
        controller.tapAlt()
        assertArrayEquals(byteArrayOf(0x1B, 0x05), controller.applyWebInput("e".toByteArray(), allowModifiers = true))
        assertEquals(TerminalModifiers(ctrl = ModifierState.Locked, alt = ModifierState.Off), controller.state.value)
        assertArrayEquals(byteArrayOf(0x15), controller.applyWebInput("u".toByteArray(), allowModifiers = true))
        assertEquals(ModifierState.Locked, controller.state.value.ctrl)

        controller.reset()
        assertEquals(TerminalModifiers(), controller.state.value)
        assertArrayEquals("a".toByteArray(), controller.applyWebInput("a".toByteArray(), allowModifiers = true))
    }

    @Test fun webInputDoesNotCorruptCjkCompositionPredictionsOrPaste() {
        val controller = TerminalModifierController()
        controller.tapCtrl()
        controller.tapAlt()
        val armed = controller.state.value

        // Chinese single characters and words must not be converted to control characters, nor consume modifier keys
        val zhSingle = "你".toByteArray(Charsets.UTF_8)
        assertArrayEquals(zhSingle, controller.applyWebInput(zhSingle, allowModifiers = true))
        assertEquals(armed, controller.state.value)

        val zhPhrase = "你好世界".toByteArray(Charsets.UTF_8)
        assertArrayEquals(zhPhrase, controller.applyWebInput(zhPhrase, allowModifiers = true))
        assertEquals(armed, controller.state.value)

        // English predictive words (multi-character) must not be split into control characters
        val word = "hello".toByteArray(Charsets.UTF_8)
        assertArrayEquals(word, controller.applyWebInput(word, allowModifiers = true))
        assertEquals(armed, controller.state.value)

        // Pasted text or pinyin composition commit (allowModifiers = false) must not be mis-converted even when it is a single ASCII letter
        val pastedSingle = "a".toByteArray(Charsets.UTF_8)
        assertArrayEquals(pastedSingle, controller.applyWebInput(pastedSingle, allowModifiers = false))
        assertEquals(armed, controller.state.value)

        val pastedBlock = "echo hi\n".toByteArray(Charsets.UTF_8)
        assertArrayEquals(pastedBlock, controller.applyWebInput(pastedBlock, allowModifiers = false))
        assertEquals(armed, controller.state.value)
    }

    @Test fun webInputAppliesModifiersToImeControlKeys() {
        val controller = TerminalModifierController()

        controller.tapAlt()
        assertArrayEquals(byteArrayOf(0x1B, 0x7F), controller.applyWebInput(byteArrayOf(0x7F), allowModifiers = true))
        assertEquals(TerminalModifiers(), controller.state.value)

        controller.tapCtrl()
        assertArrayEquals(byteArrayOf(0x08), controller.applyWebInput(byteArrayOf(0x7F), allowModifiers = true))

        controller.tapAlt()
        assertArrayEquals(byteArrayOf(0x1B, 0x0D), controller.applyWebInput(byteArrayOf(0x0D), allowModifiers = true))

        controller.tapCtrl()
        assertArrayEquals("\u001b[1;5D".toByteArray(), controller.applyWebInput("\u001b[D".toByteArray(), allowModifiers = true))
    }

    @Test fun shellSymbolsContainCommonCharactersWithUniqueTags() {
        val required = listOf("~", "`", "|", "$", "&", ";", ">", "<", "_", "\\", "'", "\"", "=", ":", "*", "(", ")", "[", "]", "{", "}", "#")
        val actual = TerminalShellSymbols.map { it.text }.toSet()
        required.forEach { sym -> assertTrue("missing symbol $sym", sym in actual) }
        assertEquals(TerminalShellSymbols.size, TerminalShellSymbols.map { it.tag }.toSet().size)
    }

    @Test fun terminalInputTypeSwitchesToTypeNullOnlyWhileModifiersAreActive() {
        val textWithAutoCorrect = InputType.TYPE_CLASS_TEXT or
            InputType.TYPE_TEXT_FLAG_MULTI_LINE or
            InputType.TYPE_TEXT_FLAG_AUTO_CORRECT

        val normal = resolveTerminalInputType(textWithAutoCorrect, modifierActive = false)
        assertEquals(InputType.TYPE_CLASS_TEXT, normal and InputType.TYPE_MASK_CLASS)
        assertEquals(0, normal and InputType.TYPE_TEXT_FLAG_AUTO_CORRECT)
        assertEquals(InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS, normal and InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS)
        assertEquals(InputType.TYPE_TEXT_FLAG_MULTI_LINE, normal and InputType.TYPE_TEXT_FLAG_MULTI_LINE)

        assertEquals(InputType.TYPE_CLASS_NUMBER, resolveTerminalInputType(InputType.TYPE_CLASS_NUMBER, modifierActive = false))
        assertEquals(InputType.TYPE_NULL, resolveTerminalInputType(textWithAutoCorrect, modifierActive = true))
        assertEquals(InputType.TYPE_NULL, resolveTerminalInputType(InputType.TYPE_CLASS_NUMBER, modifierActive = true))
    }

    @Test fun singlePrintableAsciiFilterRejectsMultiCharCjkAndControlChars() {
        assertEquals('u', TerminalKeyMapper.singlePrintableAsciiOrNull("u"))
        assertEquals('A', TerminalKeyMapper.singlePrintableAsciiOrNull("A"))
        assertEquals(' ', TerminalKeyMapper.singlePrintableAsciiOrNull(" "))
        assertEquals('.', TerminalKeyMapper.singlePrintableAsciiOrNull("."))
        assertEquals('~', TerminalKeyMapper.singlePrintableAsciiOrNull("~"))

        assertNull(TerminalKeyMapper.singlePrintableAsciiOrNull(null))
        assertNull(TerminalKeyMapper.singlePrintableAsciiOrNull(""))
        assertNull(TerminalKeyMapper.singlePrintableAsciiOrNull("ab"))
        assertNull(TerminalKeyMapper.singlePrintableAsciiOrNull("hello"))
        assertNull(TerminalKeyMapper.singlePrintableAsciiOrNull("你"))
        assertNull(TerminalKeyMapper.singlePrintableAsciiOrNull("你好"))
        assertNull(TerminalKeyMapper.singlePrintableAsciiOrNull("ｕ"))
        assertNull(TerminalKeyMapper.singlePrintableAsciiOrNull("\n"))
        assertNull(TerminalKeyMapper.singlePrintableAsciiOrNull("\u001b"))
    }

    @Test fun imeInterceptorCombinesSingleAsciiForOneShotAndLockedModifiers() {
        val controller = TerminalModifierController()
        val interceptor = TerminalImeModifierInterceptor(controller)

        // Sogou English word mode: a single letter sent via setComposingText under one-shot Ctrl activation must be converted to Ctrl+letter and end the one-shot activation
        controller.tapCtrl()
        assertTrue(interceptor.shouldHideSurroundingContext)
        assertEquals(
            TerminalImeInterceptDecision.SendDirect(byteArrayOf(0x15), resetImeComposition = false),
            interceptor.onSetComposingText("u"),
        )
        assertEquals(TerminalModifiers(), controller.state.value)
        assertFalse(interceptor.shouldHideSurroundingContext)
        assertEquals(TerminalImeInterceptDecision.PassThrough, interceptor.onSetComposingText("x"))

        // One-shot Alt activation behaves the same as Ctrl
        controller.tapAlt()
        assertEquals(
            TerminalImeInterceptDecision.SendDirect(byteArrayOf(0x1B, 'b'.code.toByte()), resetImeComposition = false),
            interceptor.onSetComposingText("b"),
        )
        assertEquals(TerminalModifiers(), controller.state.value)

        // Ctrl+Alt one-shot activated simultaneously
        controller.tapCtrl()
        controller.tapAlt()
        assertEquals(
            TerminalImeInterceptDecision.SendDirect(byteArrayOf(0x1B, 0x01), resetImeComposition = false),
            interceptor.onCommitText("a"),
        )
        assertEquals(TerminalModifiers(), controller.state.value)

        // Long-press lock: setComposingText must signal a reset of the IME composing buffer, commitText needs no restart, and the locked state persists
        controller.longPressCtrl()
        assertEquals(
            TerminalImeInterceptDecision.SendDirect(byteArrayOf(0x01), resetImeComposition = true),
            interceptor.onSetComposingText("a"),
        )
        assertEquals(ModifierState.Locked, controller.state.value.ctrl)
        assertEquals(
            TerminalImeInterceptDecision.SendDirect(byteArrayOf(0x05), resetImeComposition = false),
            interceptor.onCommitText("e"),
        )
        assertEquals(ModifierState.Locked, controller.state.value.ctrl)

        // Ctrl locked + Alt one-shot: consumes Alt, keeps Ctrl locked, and requires resetting the composing buffer
        controller.tapAlt()
        assertEquals(
            TerminalImeInterceptDecision.SendDirect(byteArrayOf(0x1B, 0x15), resetImeComposition = true),
            interceptor.onSetComposingText("u"),
        )
        assertEquals(TerminalModifiers(ctrl = ModifierState.Locked, alt = ModifierState.Off), controller.state.value)
    }

    @Test fun imeInterceptorPreservesCjkWordsAndPassThroughComposition() {
        val controller = TerminalModifierController()
        val interceptor = TerminalImeModifierInterceptor(controller)
        controller.tapCtrl()
        val armed = controller.state.value

        // Han characters, Chinese phrases, and full English words pass through directly without consuming Ctrl
        assertEquals(TerminalImeInterceptDecision.PassThrough, interceptor.onCommitText("你"))
        assertEquals(TerminalImeInterceptDecision.PassThrough, interceptor.onCommitText("你好"))
        assertEquals(TerminalImeInterceptDecision.PassThrough, interceptor.onCommitText("hello"))
        assertEquals(armed, controller.state.value)

        // When multi-character composition falls back to a single letter and is then committed, it is still pass-through composition and must not be mistakenly turned into Ctrl+N
        assertEquals(TerminalImeInterceptDecision.PassThrough, interceptor.onSetComposingText("ni"))
        assertFalse(interceptor.shouldHideSurroundingContext)
        assertEquals(TerminalImeInterceptDecision.PassThrough, interceptor.onSetComposingText("n"))
        assertEquals(TerminalImeInterceptDecision.PassThrough, interceptor.onCommitText("n"))
        assertEquals(armed, controller.state.value)

        // After pass-through composition ends, surrounding context hiding and single-letter interception are restored
        assertTrue(interceptor.shouldHideSurroundingContext)
        assertEquals(
            TerminalImeInterceptDecision.SendDirect(byteArrayOf(0x15), resetImeComposition = false),
            interceptor.onSetComposingText("u"),
        )
        assertEquals(TerminalModifiers(), controller.state.value)

        // finishComposingText and an empty string can also reset the pass-through composition flag
        controller.tapAlt()
        assertEquals(TerminalImeInterceptDecision.PassThrough, interceptor.onSetComposingText("中文"))
        assertFalse(interceptor.shouldHideSurroundingContext)
        interceptor.onFinishComposingText()
        assertTrue(interceptor.shouldHideSurroundingContext)
        assertEquals(TerminalImeInterceptDecision.PassThrough, interceptor.onSetComposingText("中文"))
        assertEquals(TerminalImeInterceptDecision.PassThrough, interceptor.onSetComposingText(""))
        assertTrue(interceptor.shouldHideSurroundingContext)
    }
}
