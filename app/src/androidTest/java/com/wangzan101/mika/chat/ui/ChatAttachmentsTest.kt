package com.wangzan101.mika.chat.ui

import com.wangzan101.mika.ChineseUi
import com.wangzan101.mika.cap.sandbox.AttachmentFailure
import com.wangzan101.mika.cap.sandbox.AttachmentFailureReason
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import android.graphics.Bitmap
import android.net.Uri
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.isSelected
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.material3.Text
import androidx.core.content.FileProvider
import androidx.test.espresso.Espresso
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.wangzan101.mika.chat.AttachFilesProvider
import com.wangzan101.mika.ui.theme.MikaTheme
import com.wangzan101.mika.ui.theme.MikaType
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.ByteArrayOutputStream
import java.io.File

/** Attachments on the chat screen: the "+" callback, the photo album page, the row of pending attachments above the input box, and how sent messages are drawn. */
@RunWith(AndroidJUnit4::class)
class ChatAttachmentsTest {
    @get:Rule(order = Int.MIN_VALUE) val chinese = ChineseUi()

    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    /** Fake images: each one is a blank 40×30 bitmap; nothing is read from the phone. */
    private val images = AttachImages { _, _ -> ImageBitmap(40, 30) }

    private fun composer(
        attachments: List<PendingAttachment> = emptyList(),
        text: String = "",
        mode: ComposerMode = ComposerMode.Idle,
        rejected: List<AttachmentFailure> = emptyList(),
        onSend: () -> Unit = {},
        onPlus: (() -> Unit)? = null,
        attachBlocked: Boolean = false,
    ) = compose.setContent {
        MikaTheme {
            CompositionLocalProvider(LocalAttachImages provides images) {
                var t by remember { mutableStateOf(text) }
                Box(Modifier.fillMaxSize()) {
                    Composer(
                        Modifier, t, { t = it }, mode, hasHistory = false, onSend = onSend, onStop = {},
                        onPlus = onPlus,
                        attachBlocked = attachBlocked,
                        attachments = attachments,
                        rejected = rejected,
                    )
                }
            }
        }
    }

    @Test fun rejectedAttachmentsShowTheirIndividualReasons() {
        composer(rejected = listOf(
            AttachmentFailure("big.zip", AttachmentFailureReason.TOO_LARGE),
            AttachmentFailure("photo.jpg", AttachmentFailureReason.LOW_DEVICE_SPACE),
            AttachmentFailure("notes.txt", AttachmentFailureReason.IO_ERROR),
        ))
        compose.onNodeWithText("big.zip：超过", substring = true).assertIsDisplayed()
        compose.onNodeWithText("photo.jpg：手机存储空间不足", substring = true).assertIsDisplayed()
        compose.onNodeWithText("notes.txt：无法读取或复制", substring = true).assertIsDisplayed()
    }

    @Test fun plusOpensTheSheetThroughCallback() {
        var opened = 0
        composer(onPlus = { opened++ })
        compose.onNodeWithContentDescription(AttachCopy.ADD).performClick()
        assertEquals(1, opened)
    }

    @Test fun waitingForAnAnswerCanStillOpenTheSheet() {
        var opened = 0
        composer(mode = ComposerMode.Answer, onPlus = { opened++ })
        compose.onNodeWithContentDescription(AttachCopy.ADD).assertIsDisplayed().performClick()
        assertEquals(1, opened)
    }

    @Test fun blockedAttachmentsKeepThePlusButOnlyExplain() {
        var opened = 0
        composer(onPlus = { opened++ }, attachBlocked = true)
        compose.onNodeWithContentDescription(AttachCopy.ADD).performClick()
        assertEquals(0, opened)
    }

    @Test fun noPlusWhenAttachmentsAreOff() {
        composer()
        compose.onAllNodesWithContentDescription(AttachCopy.ADD).assertCountEquals(0)
    }

    @Test fun trayShowsPhotosAndFileCardsAndAttachmentsAloneCanBeSent() {
        var sent = 0
        composer(
            listOf(
                PendingAttachment("content://m/1", "a.jpg", 1000),
                PendingAttachment("content://m/2", "b.png", 1000),
                PendingAttachment("content://f/1", "租房合同.pdf", 1200 * 1024),
            ),
            onSend = { sent++ },
        )
        compose.onAllNodesWithTag("tray-photo").assertCountEquals(2)
        compose.onAllNodesWithTag("tray-file").assertCountEquals(1)
        compose.onNodeWithText("租房合同.pdf").assertIsDisplayed()
        compose.onNodeWithText("1.2 MB").assertIsDisplayed()
        compose.onNodeWithContentDescription(AttachCopy.remove("a.jpg")).assertIsDisplayed()
        compose.onNodeWithContentDescription("发送").assertIsEnabled().performClick()
        assertEquals(1, sent)
    }

    @Test fun sendIsOffWithNothingToSend() {
        composer()
        compose.onNodeWithContentDescription("发送").assertIsNotEnabled()
    }

    @Test fun removingFromTheTrayCallsBack() {
        val removed = mutableListOf<String>()
        compose.setContent {
            MikaTheme {
                CompositionLocalProvider(LocalAttachImages provides images) {
                    PendingTray(listOf(PendingAttachment("content://f/9", "a.pdf", 10)), { removed += it })
                }
            }
        }
        compose.onNodeWithContentDescription(AttachCopy.remove("a.pdf")).performClick()
        assertEquals(listOf("content://f/9"), removed)
    }

    @Test fun clickingLocalTrayItemsOpensThem() {
        val opened = mutableListOf<String>()
        val removed = mutableListOf<String>()
        compose.setContent {
            MikaTheme {
                CompositionLocalProvider(LocalAttachImages provides images) {
                    PendingTray(
                        items = listOf(
                            PendingAttachment("content://m/1", "a.jpg", 1000),
                            PendingAttachment("content://f/9", "a.pdf", 10),
                        ),
                        onRemove = { removed += it },
                        onOpen = { opened += it.uri },
                    )
                }
            }
        }
        compose.onNodeWithTag("tray-photo").assertHasClickAction().performClick()
        compose.onNodeWithTag("tray-file").assertHasClickAction().performClick()
        assertEquals(listOf("content://m/1", "content://f/9"), opened)
        assertEquals(emptyList<String>(), removed)
    }

    @Test fun localPendingAttachmentOpensInFileViewerAndMissingReturnsFalse() {
        val context = compose.activity
        assertFalse(runBlocking { AttachFiles.openPending(context, "content://nonexistent.invalid/missing.txt", "missing.txt") })
        val dir = File(context.cacheDir, "attach/viewing").apply { mkdirs() }
        val file = File(dir, "pending-preview.txt").apply { writeText("pending preview body") }
        try {
            val uri = FileProvider.getUriForFile(context, AttachFilesProvider.authority(context.packageName), file).toString()
            compose.setContent {
                MikaTheme {
                    CompositionLocalProvider(LocalAttachImages provides images) {
                        PendingTray(listOf(PendingAttachment(uri, "pending-preview.txt", file.length())), onRemove = {})
                    }
                }
            }
            compose.onNodeWithTag("tray-file").performClick()
            compose.waitUntil(5_000) { compose.onAllNodesWithTag("viewer.text").fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithText("pending preview body", substring = true).assertIsDisplayed()
            Espresso.pressBack()
        } finally {
            file.delete()
        }
    }

    @Test fun externalUriPendingAttachmentCopiesToViewingAndOpensInFileViewer() {
        val context = compose.activity
        val file = File(context.cacheDir, "external-pending.txt").apply { writeText("copied external body") }
        try {
            val uri = Uri.fromFile(file).toString()
            compose.setContent {
                MikaTheme {
                    CompositionLocalProvider(LocalAttachImages provides images) {
                        PendingTray(listOf(PendingAttachment(uri, "external-pending.txt", file.length())), onRemove = {})
                    }
                }
            }
            compose.onNodeWithTag("tray-file").performClick()
            compose.waitUntil(5_000) { compose.onAllNodesWithTag("viewer.text").fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithText("copied external body", substring = true).assertIsDisplayed()
            Espresso.pressBack()
        } finally {
            file.delete()
        }
    }

    private fun photosPage(access: PhotoAccess, recent: List<PendingAttachment>?, selected: List<PendingAttachment> = emptyList(), onGrant: () -> Unit = {}) =
        compose.setContent {
            MikaTheme {
                CompositionLocalProvider(LocalAttachImages provides images) {
                    PlusPhotosPage(access, recent, selected, {}, onGrant, {}, {})
                }
            }
        }

    @Test fun photosPageWithoutPhotoAccessExplainsAndOffersToAllow() {
        var granted = 0
        photosPage(PhotoAccess.None, emptyList(), onGrant = { granted++ })
        compose.onNodeWithText(AttachCopy.NEED_ACCESS).assertIsDisplayed()
        compose.onNodeWithText(AttachCopy.GRANT).performClick()
        assertEquals(1, granted)
        compose.onAllNodesWithTag("recent-photo").assertCountEquals(0)
    }

    @Test fun photosPageListsRecentPhotosWithNumberedSelection() {
        val recent = (1..6).map { PendingAttachment("content://m/$it", "p$it.jpg", 1, photo = true) }
        photosPage(PhotoAccess.Full, recent, selected = listOf(recent[4], recent[1]))
        compose.onNodeWithText(AttachCopy.RECENT).assertIsDisplayed()
        compose.onNodeWithText(AttachCopy.ALL).assertIsDisplayed()
        compose.onAllNodesWithTag("recent-photo").assertCountEquals(6)
        compose.onAllNodes(hasTestTag("recent-photo") and isSelected()).assertCountEquals(2)
        compose.onNodeWithText("1").assertIsDisplayed()
        compose.onNodeWithText("2").assertIsDisplayed()
    }

    @Test fun partialAccessOffersToChangeTheSelection() {
        photosPage(PhotoAccess.Partial, listOf(PendingAttachment("content://m/1", "p.jpg", 1, photo = true)))
        compose.onNodeWithText(AttachCopy.RECENT_PARTIAL).assertIsDisplayed()
        compose.onNodeWithText(AttachCopy.CHANGE).assertIsDisplayed()
    }

    /** Photo strip: a few fake photos plus a "More" at the end. [fontScale] is applied on top of the system font scale, [width] is a narrow screen, [extra] is drawn below the photo strip. */
    private fun recentRow(
        recent: List<PendingAttachment> = (1..4).map { PendingAttachment("content://m/$it", "p$it.jpg", 1, photo = true) },
        selected: List<PendingAttachment> = emptyList(),
        onToggle: (PendingAttachment) -> Unit = {},
        onPreview: ((PendingAttachment) -> Unit)? = null,
        onMore: () -> Unit = {},
        fontScale: Float = 1f,
        width: Dp = 320.dp,
        extra: @Composable () -> Unit = {},
    ) = compose.setContent {
        val density = LocalDensity.current
        MikaTheme {
            CompositionLocalProvider(
                LocalAttachImages provides images,
                LocalDensity provides Density(density.density, density.fontScale * fontScale),
            ) {
                Column {
                    Box(Modifier.width(width)) { PlusRecentRow(recent, selected, onToggle, onMore, onPreview = onPreview) }
                    extra()
                }
            }
        }
    }

    /** A real 40×30 PNG for the viewer page to decode. */
    private fun png(): ByteArray = ByteArrayOutputStream().also { out ->
        Bitmap.createBitmap(40, 30, Bitmap.Config.ARGB_8888).compress(Bitmap.CompressFormat.PNG, 100, out)
    }.toByteArray()

    /** A real photo stored in the FileProvider that the viewer page can read. */
    private fun viewablePhoto(): Pair<File, PendingAttachment> {
        val context = compose.activity
        val file = File(context.cacheDir, "attach/viewing/recent-preview.png").apply { parentFile?.mkdirs(); writeBytes(png()) }
        val uri = FileProvider.getUriForFile(context, AttachFilesProvider.authority(context.packageName), file).toString()
        return file to PendingAttachment(uri, "recent-preview.png", file.length(), photo = true)
    }

    /** Waits for a tag to appear. At the moment the viewer page starts up and neither screen is registered yet, no screen can be found, so keep waiting. */
    private fun waitForKey(tag: String) = compose.waitUntil(5_000) {
        try {
            compose.onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty()
        } catch (e: IllegalStateException) {
            false
        }
    }

    @Test fun moreTileKeepsItsLabelOnOneLineWithLargeFonts() {
        // 320dp narrow screen with 1.3x font scale: a four-character label doesn't fit here; before the fix it wrapped into "All pho/to"
        recentRow(fontScale = 1.3f) {
            // Draw the same text again with no width constraint to compare widths: when not ellipsized, both are equally wide
            Text(AttachCopy.MORE, Modifier.testTag("unconstrained-label"), style = MikaType.Caption)
        }
        val label = compose.onNodeWithTag("plus-more-photos-label", useUnmergedTree = true)
        val layout = mutableListOf<TextLayoutResult>()
        label.performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layout) }
        assertEquals(1, layout.single().lineCount)
        val inTile = label.getBoundsInRoot()
        val full = compose.onNodeWithTag("unconstrained-label", useUnmergedTree = true).getBoundsInRoot()
        assertTrue("label was cut down: $inTile vs $full", inTile.right - inTile.left >= full.right - full.left - 1.dp)
        assertTrue("label was clipped: $inTile vs $full", inTile.bottom - inTile.top >= full.bottom - full.top - 1.dp)
        val tile = compose.onNodeWithTag("plus-more-photos").getBoundsInRoot()
        assertTrue("label leaves its tile: $inTile vs $tile", inTile.left >= tile.left && inTile.right <= tile.right && inTile.top >= tile.top && inTile.bottom <= tile.bottom)
    }

    @Test fun moreTileOpensTheRecentPhotosPage() {
        var opened = 0
        recentRow(onMore = { opened++ })
        compose.onNodeWithTag("plus-more-photos").assertHasClickAction().performClick()
        assertEquals(1, opened)
    }

    @Test fun longPressPreviewsAResentPhotoWithoutChangingTheSelection() {
        val recent = (1..4).map { PendingAttachment("content://m/$it", "p$it.jpg", 1, photo = true) }
        val toggled = mutableListOf<String>()
        val previewed = mutableListOf<String>()
        recentRow(recent, selected = listOf(recent[0]), onToggle = { toggled += it.uri }, onPreview = { previewed += it.uri })
        val cells = compose.onAllNodesWithTag("recent-photo")
        // Long-press the already-selected 1st photo: preview only; it stays selected with the same index
        cells[0].performTouchInput { longClick() }
        assertEquals(listOf("content://m/1"), previewed)
        cells[0].assertIsSelected()
        compose.onNodeWithText("1").assertIsDisplayed()
        // Long-press the unselected 3rd photo: preview only, it does not get selected
        cells[2].performTouchInput { longClick() }
        assertEquals(listOf("content://m/1", "content://m/3"), previewed)
        compose.onAllNodes(hasTestTag("recent-photo") and isSelected()).assertCountEquals(1)
        assertEquals(emptyList<String>(), toggled)
        // A tap still selects or deselects, without previewing
        cells[1].performClick()
        assertEquals(listOf("content://m/2"), toggled)
        assertEquals(2, previewed.size)
    }

    @Test fun longPressOpensTheFullSizeViewerFromTheStrip() {
        val (file, photo) = viewablePhoto()
        try {
            recentRow(listOf(photo))
            compose.onAllNodesWithTag("recent-photo")[0].performTouchInput { longClick() }
            waitForKey("viewer.image")
            compose.onNodeWithTag("viewer.image").assertIsDisplayed()
        } finally {
            file.delete()
        }
    }

    @Test fun longPressOpensTheFullSizeViewerFromTheGrid() {
        val (file, photo) = viewablePhoto()
        try {
            photosPage(PhotoAccess.Full, listOf(photo))
            compose.onAllNodesWithTag("recent-photo")[0].performTouchInput { longClick() }
            waitForKey("viewer.image")
            compose.onNodeWithTag("viewer.image").assertIsDisplayed()
        } finally {
            file.delete()
        }
    }

    @Test fun plusSheetGroupsIntoAttachTurnAndReuse() {
        // Avoid the first-open photo permission prompt interrupting the assertions
        RecentPhotos.markAsked(compose.activity)
        compose.setContent {
            MikaTheme {
                ChatPlusSheet(
                    selected = emptyList(),
                    onDismiss = {},
                    onPicked = {},
                    onToggle = { false },
                    onFull = {},
                    onDeviceFiles = null,
                    onPaste = {},
                    onTeach = {},
                    tasks = emptyList(),
                    onPickTask = {},
                    onPickSkill = {},
                )
            }
        }
        // First row: four buttons; middle row: Teach Claire and Skills; below: a "Common tasks" row
        listOf("plus-camera", "plus-album", "plus-files", "plus-clipboard", "plus-teach", "plus-skills")
            .forEach { compose.onNodeWithTag(it).assertExists() }
        compose.onNodeWithText("常用任务").assertExists()
        // Browser is not listed directly on the panel
        compose.onAllNodesWithText("浏览器").assertCountEquals(0)
        // "Common tasks" contains only common tasks, no saved lists or flows
        compose.onNodeWithText("常用任务").performClick()
        compose.onAllNodesWithText("已存清单").assertCountEquals(0)
        compose.onAllNodesWithText("流程").assertCountEquals(0)
    }

    @Test fun plusSheetHasChangeModelRow() {
        RecentPhotos.markAsked(compose.activity)
        var opened = 0
        compose.setContent {
            MikaTheme {
                ChatPlusSheet(
                    selected = emptyList(),
                    mainModel = MainModelUi(available = true, label = "DeepSeek V3"),
                    onMainModel = { opened++ },
                    onDismiss = {}, onPicked = {}, onToggle = { false }, onFull = {}, onDeviceFiles = null, onPaste = {},
                    onTeach = {}, tasks = emptyList(), onPickTask = {}, onPickSkill = {},
                )
            }
        }
        compose.onNodeWithText("换模型").assertExists()
        compose.onNodeWithText("默认 · DeepSeek V3").assertExists()
        compose.onNodeWithTag("plus-model").performClick()
        compose.runOnIdle { org.junit.Assert.assertEquals(1, opened) }
    }

    private fun bubble(text: String) = compose.setContent {
        MikaTheme {
            CompositionLocalProvider(LocalAttachImages provides images) {
                Box(Modifier.width(360.dp)) { UserBubble(text, "c-test") }
            }
        }
    }

    @Test fun sentMessageShowsPhotosFilesAndWordsButNoPaths() {
        bubble(
            "帮我看看这些\nAttachment:/workspace/inbox/a.jpg(1 KB)\nAttachment:/workspace/inbox/b.jpg(1 KB)\n" +
                "Attachment:/workspace/inbox/c.webp(1 KB)\nAttachment:/workspace/inbox/租房合同 (1).pdf(48 KB)",
        )
        compose.onAllNodesWithTag("sent-photo").assertCountEquals(3)
        compose.onAllNodesWithTag("sent-file").assertCountEquals(1)
        compose.onNodeWithText("租房合同 (1).pdf").assertIsDisplayed()
        compose.onNodeWithText("48 KB").assertIsDisplayed()
        compose.onNodeWithText("帮我看看这些").assertIsDisplayed()
        compose.onAllNodesWithText("/workspace", substring = true).assertCountEquals(0)
        compose.onAllNodesWithText("Attachment:", substring = true).assertCountEquals(0)
    }

    /** A message saved by an older version still shows its photo, without the old prefix or path. */
    @Test fun singlePhotoAloneHasNoWordsBubble() {
        bubble("附件:/workspace/inbox/a.jpg(1 KB)")
        compose.onAllNodesWithTag("sent-photo").assertCountEquals(1)
        compose.onAllNodesWithText("附件", substring = true).assertCountEquals(0)
    }

    @Test fun plainMessageIsUnchanged() {
        bubble("明天早上 8 点提醒我带伞")
        compose.onNodeWithText("明天早上 8 点提醒我带伞").assertIsDisplayed()
        compose.onAllNodesWithTag("sent-photo").assertCountEquals(0)
        compose.onAllNodesWithTag("sent-file").assertCountEquals(0)
    }
}
