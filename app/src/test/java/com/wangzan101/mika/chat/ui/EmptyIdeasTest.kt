package com.wangzan101.mika.chat.ui

import com.wangzan101.mika.settings.RecommendedTask
import com.wangzan101.mika.ui.theme.MikaIcons
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import kotlin.random.Random

class EmptyIdeasTest {
    private fun idea(id: String, scene: String? = null, promo: Boolean = false) =
        Idea(RecommendedTask(id, id, id), MikaIcons.Spark, scene, if (promo) id else null)

    /** Unclicked promos come first; when all three are present, only they are shown. */
    @Test fun promosComeFirst() {
        val promos = listOf(idea("star", promo = true), idea("follow", promo = true), idea("group", promo = true))
        val picked = pickIdeas(promos, listOf(idea("a", "food")), Random(1)) { error("用不到补位") }
        assertEquals(listOf("star", "follow", "group"), picked.map { it.task.id })
    }

    /** After a promo is clicked, its vacated slot is filled from the library, with distinct scenes. */
    @Test fun libraryFillsWithDistinctScenes() {
        val library = listOf(idea("f1", "food"), idea("f2", "food"), idea("f3", "food"), idea("g1", "go"), idea("s1", "shop"))
        repeat(20) { seed ->
            val picked = pickIdeas(listOf(idea("star", promo = true)), library, Random(seed)) { emptyList() }
            assertEquals(3, picked.size)
            assertEquals("star", picked.first().task.id)
            val scenes = picked.drop(1).map { it.scene }
            assertEquals(scenes.distinct(), scenes)
        }
    }

    /** When none of the library apps are installed, fill up with system-action examples. */
    @Test fun fillerCoversMissingApps() {
        val picked = pickIdeas(emptyList(), emptyList(), Random(0)) { listOf(idea("maps"), idea("camera"), idea("sms"), idea("dark")) }
        assertEquals(3, picked.size)
    }

    /** Each set can produce three distinct scenes, and excludes things like claiming coins or check-ins. */
    @Test fun librarySetsCoverThreeScenes() {
        val root = Json.parseToJsonElement(File("src/main/assets/chat/empty_ideas.json").readText()).jsonObject
        listOf("zh", "intl").forEach { set ->
            val scenes = root.getValue(set).jsonArray.map { it.jsonObject.getValue("scene").jsonPrimitive.content }
            assertTrue("$set 场景不足三种", scenes.distinct().size >= 3)
            assertTrue("$set 不该有 perk", "perk" !in scenes)
            scenes.forEach { assertTrue("$set 场景 $it 没有图标", sceneIcon(it) != MikaIcons.Spark) }
        }
    }
}
