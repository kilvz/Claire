package com.wangzan101.mika

import com.wangzan101.mika.core.rules.CompiledCalls
import com.wangzan101.mika.media.Mimes
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Use takeWhole(core/model/TextCut.kt) to truncate text, not take(Int) on String: take cuts by UTF-16 units, and when the cut point falls in the middle of an emoji it leaves half a character,
 * which shows up as a question mark when sent to the model, written to disk, or displayed. The source doesn't reveal whether the receiver of `.take(` is a String or a List, so check the compiled output; take on lists and sequences is unaffected.
 * This checks app; the core one is in RepoRulesTest.stringsAreCutWhole.
 */
class TextCutRuleTest {
    @Test fun stringsAreCutWhole() {
        val classes = CompiledCalls.classesOf(Mimes::class.java)
        assertTrue("没读到 app 的编译产物 $classes,这条规则没有真的在查", CompiledCalls.takeWholeCallers(classes).isNotEmpty())
        val baseline = setOf<String>()
        val bad = CompiledCalls.stringTakeCallers(classes) - baseline
        assertTrue("这些类对 String 用了 take(n) $bad:改成 takeWhole(n)(import com.wangzan101.mika.core.model.takeWhole);" +
            "取第一个字用 firstWhole()。确实只会遇到 ASCII、不想改的,把类名加进本条的 baseline 并写明原因", bad.isEmpty())
    }
}
