package com.wangzan101.mika.chat.ui

import com.wangzan101.mika.R
import com.wangzan101.mika.chat.DeleteImpact
import org.junit.Assert.assertEquals
import org.junit.Test

/** First sentence of the delete-conversation confirmation: a chat inside a project does not delete the shared workspace, so it does not say "and the files inside will be deleted too". */
class DeleteConversationDialogCopyTest {
    @Test fun onlyAChatOutsideAProjectSaysItsFilesGo() {
        assertEquals(R.string.drawer_delete_body, deleteBodyRes(DeleteImpact(runningTask = false, schedules = 0)))
        assertEquals(R.string.drawer_delete_body, deleteBodyRes(DeleteImpact(runningTask = true, schedules = 1, keptChildren = 2)))
        assertEquals(R.string.drawer_delete_body_project, deleteBodyRes(DeleteImpact(runningTask = false, schedules = 0, sharedWorkspace = true)))
    }
}
