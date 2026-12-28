package com.wangzan101.mika.core.docs

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.security.MessageDigest

/**
 * docs/readme/ 下的几份译文跟得上仓库首页的英文 README.md:
 *  - 每份译文开头有 `<!-- translated-from: README.md @ <指纹> -->`,指纹是翻译时 README.md 的 [fingerprint];
 *    README.md 改了而译文没跟着改,这里失败并列出哪几份过期了;
 *  - 译文和 README.md 的 `## ` 小节一样多,用到的本地图片一样(各自按所在目录解析成仓库里的路径再比);网上的徽章图各语言自己写,不比。
 *    文件名里带语言段的图(`download.zh-CN.light.svg`,见 tools/brand/readme_buttons.py)是各语言各一份的同一张图,去掉语言段再比。
 * 生成段落只在 README.md 和简体中文 [ReadmeSections.README_ZH] 里,由 [ReadmeSectionsTest] 守着;其他译文不能有。
 */
class ReadmeTranslationsTest {
    private val root = File("..").canonicalFile
    private val source get() = File(root, ReadmeSections.README).readText()

    @Test fun translationsAreUpToDate() {
        val current = fingerprint(source)
        val stale = TRANSLATIONS.mapNotNull { name ->
            val marker = MARKER.find(File(root, name).readText())?.groupValues?.get(1)
            when (marker) {
                null -> "$name is missing <!-- translated-from: README.md @ $current --> at the top"
                current -> null
                else -> "$name was translated from an older README.md ($marker); update the translation for the changes in README.md, then change the translated-from at the top to $current"
            }
        }
        assertTrue("README translations are stale (README.md now has fingerprint $current):\n" + stale.joinToString("\n"), stale.isEmpty())
    }

    @Test fun translationsKeepStructure() {
        val sections = sections(source)
        val images = localImages(source, ReadmeSections.README)
        val bad = TRANSLATIONS.flatMap { name ->
            val text = File(root, name).readText()
            listOfNotNull(
                sections(text).takeIf { it != sections }?.let { "$name has $it ## sections, README.md has $sections" },
                localImages(text, name).takeIf { it != images }?.let { "$name has different local images from README.md: extra ${it - images}, missing ${images - it}" },
            )
        }
        assertTrue("README translations do not match the structure of README.md:\n" + bad.joinToString("\n"), bad.isEmpty())
    }

    @Test fun translationsHaveNoGeneratedBlocks() {
        val bad = TRANSLATIONS.filter { "<!-- generated:" in File(root, it).readText() }
        assertTrue("generated sections belong only in README.md; replace them in translations with a one-line pointer:$bad", bad.isEmpty())
    }

    @Test fun localizedImagesCountAsOne() {
        val en = localImages("""<img src="docs/media/readme/download.en.light.svg" />""", ReadmeSections.README)
        val ja = localImages("""<img src="../media/readme/download.ja.light.svg" />""", "docs/readme/README.ja.md")
        assertEquals(en, ja)
        assertNotEquals(en, localImages("""<img src="../media/readme/hero.webp" />""", "docs/readme/README.ja.md"))
    }

    @Test fun fingerprintIgnoresGeneratedBlocksAndLineEndings() {
        val a = "前\n${ReadmeSections.start("x")}\n旧\n${ReadmeSections.end("x")}\n后\n"
        val b = "前\r\n${ReadmeSections.start("x")}\r\n新的清单\r\n${ReadmeSections.end("x")}\r\n后\r\n"
        assertEquals(fingerprint(a), fingerprint(b))
        assertNotEquals(fingerprint(a), fingerprint(a.replace("后", "改了")))
        assertEquals(12, fingerprint(a).length)
    }

    companion object {
        /** 译文都在 docs/ 下,core/build.gradle.kts 里测试的 docsDir 输入已经盖住;放到别处要另加输入。 */
        val TRANSLATIONS = listOf(ReadmeSections.README_ZH) +
            listOf("zh-Hant", "ja", "ko", "es", "tr", "vi", "pt", "ru", "id", "ar", "fa", "ug", "ug-Latn").map { "docs/readme/README.$it.md" }
        private val MARKER = Regex("""<!-- translated-from: README\.md @ ([0-9a-f]+) -->""")
        private val GENERATED = Regex("""<!-- generated:([\w-]+):start -->.*?<!-- generated:\1:end -->""", RegexOption.DOT_MATCHES_ALL)

        /** SHA-256 of README.md with generated sections (markers included) removed and line endings normalized, truncated to the first 12 hex digits. Generated sections change with the code, so they don't count as changes a translation must follow. */
        fun fingerprint(readme: String): String {
            val text = GENERATED.replace(readme.replace("\r\n", "\n"), "")
            return MessageDigest.getInstance("SHA-256").digest(text.toByteArray()).joinToString("") { "%02x".format(it) }.take(12)
        }

        private fun prose(text: String): List<String> {
            var fenced = false
            return text.lines().filter { line ->
                if (line.trimStart().startsWith("```")) { fenced = !fenced; false } else !fenced
            }
        }

        private fun sections(text: String) = prose(text).count { it.startsWith("## ") }

        /** 图片文件名里的语言段,和 TRANSLATIONS 加英文对得上。 */
        private val LANGUAGE = Regex("""\.(en|zh-CN|zh-Hant|ja|ko|es|tr|vi|pt|ru|id|ar|fa|ug-Latn|ug)\.(?=[^/]+$)""")
        private val IMAGE = Regex("""<img\s[^>]*\bsrc="([^"]+)"|!\[[^\]]*]\(([^)\s]+)""")

        /** Local images in [text], resolved to repo paths relative to the directory of the file at [path] (relative to the repo root), so different relative notations per language still compare. */
        private fun localImages(text: String, path: String): Set<String> {
            val dir = File(path).parentFile
            return IMAGE.findAll(prose(text).joinToString("\n")).map { it.groupValues[1].ifEmpty { it.groupValues[2] } }
                .filter { "://" !in it }.map { (if (dir == null) File(it) else File(dir, it)).normalize().invariantSeparatorsPath.replace(LANGUAGE, ".") }.toSet()
        }
    }
}
