package com.wangzan101.mika.chat

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class PersonalHistoryImportTest {
    @get:Rule val tmp = TemporaryFolder()

    private fun personalFile(files: File, body: String) =
        File(files, "personal/main-v1.json").apply { parentFile!!.mkdirs(); writeText(body) }

    /** The old personal assistant main conversation is migrated into one ordinary conversation: each user message becomes a turn, and later replies (including task results delivered afterwards) are appended to the answer; the old directory is deleted once migration is done. */
    @Test fun oldPersonalHistoryBecomesOneOrdinaryConversation() {
        val files = tmp.newFolder("files")
        personalFile(files, """{"messages":[
            {"id":"0","role":"assistant","text":"欢迎","at":1},
            {"id":"1","role":"user","text":"帮我查电量","at":10,"taskId":null},
            {"id":"2","role":"assistant","text":"好的，我去查","at":11},
            {"id":"3","role":"assistant","text":"电量 80%","at":20,"taskId":"t1"},
            {"id":"4","role":"user","text":"谢谢","at":30}
        ],"tasks":[{"id":"t1","conversationId":"c1","title":"查电量","goal":"查电量","sourceId":"1","at":10}],"summary":"x","covered":0}""")
        File(files, "personal/replays/t1").mkdirs()
        val store = ConversationStore(tmp.newFolder("chats"))

        assertTrue(PersonalHistoryImport.run(files, store, "个人助手"))

        val turns = store.turns(PersonalHistoryImport.CONVERSATION_ID)
        assertEquals(listOf("帮我查电量", "谢谢"), turns.map { it.userText })
        assertEquals("欢迎\n\n好的，我去查\n\n电量 80%", turns[0].outcome)
        assertEquals(10L, turns[0].atMs)
        assertEquals("个人助手", store.title(PersonalHistoryImport.CONVERSATION_ID))
        assertFalse(File(files, "personal").exists())
    }

    /** Running again (e.g. killed halfway through the move, or an old backup restored) never overwrites an already imported conversation. */
    @Test fun runningAgainNeverOverwritesTheImportedConversation() {
        val files = tmp.newFolder("files")
        val store = ConversationStore(tmp.newFolder("chats"))
        personalFile(files, """{"messages":[{"id":"1","role":"user","text":"第一次","at":1}]}""")
        PersonalHistoryImport.run(files, store, "个人助手")
        personalFile(files, """{"messages":[{"id":"1","role":"user","text":"第二次","at":1}]}""")

        assertFalse(PersonalHistoryImport.run(files, store, "个人助手"))
        assertEquals(listOf("第一次"), store.turns(PersonalHistoryImport.CONVERSATION_ID).map { it.userText })
        assertFalse(File(files, "personal").exists())
    }

    @Test fun recoveryCopySurvivesImportAndLaterStartupWithoutHistory() {
        val files = tmp.newFolder("files")
        val store = ConversationStore(tmp.newFolder("chats"))
        val history = personalFile(files, """{"messages":[{"role":"user","text":"新记录"}]}""")
        val recovery = File(history.path + ".unreadable-111").apply { writeText("旧记录") }
        val replay = File(files, "personal/replays/t1").apply { mkdirs() }

        assertTrue(PersonalHistoryImport.run(files, store, "个人助手"))
        assertFalse(history.exists())
        assertFalse(replay.exists())
        assertEquals("旧记录", recovery.readText())
        assertFalse(PersonalHistoryImport.run(files, store, "个人助手"))
        assertEquals("旧记录", recovery.readText())
    }

    @Test fun nothingToImportLeavesConversationsAlone() {
        val files = tmp.newFolder("files")
        val store = ConversationStore(tmp.newFolder("chats"))
        assertFalse(PersonalHistoryImport.run(files, store, "个人助手"))
        assertFalse(store.exists(PersonalHistoryImport.CONVERSATION_ID))
    }
}
