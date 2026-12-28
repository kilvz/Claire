package com.wangzan101.mika.core.export

/**
 * The choices for one export: conversation id, which message blocks are checked, and content options.
 * When [allSelected] is true, [blocks] is not consulted (everything is selected by default); an empty set with [allSelected] false means nothing at all.
 */
data class ExportSelection(
    val conversationId: String,
    val blocks: Set<ExportBlockId> = emptySet(),
    val allSelected: Boolean = true,
)

@JvmInline
value class ExportBlockId(val value: String)

/** Stable ids of message blocks; the conversation is append-only, so turn numbers and steer positions never change after being stored. */
object ExportIds {
    fun user(turn: Int) = ExportBlockId("u$turn")
    fun steer(turn: Int, index: Int) = ExportBlockId("m$turn-$index")
    fun answer(turn: Int) = ExportBlockId("r$turn")
}

data class ExportContent(
    val includeToolSteps: Boolean = false,
    val includeAttachments: Boolean = true,
    val includeScreens: Boolean = true,
    val includeTimestamps: Boolean = false,
    val includeModel: Boolean = false,
    val redaction: RedactionLevel = RedactionLevel.Secrets,
)

enum class RedactionLevel { Secrets, SecretsAndPii }

/** Things that could not be carried over as-is during export; listed for humans at the end of the document by [ExportLabels.line], and written as [Code.wire] in JSON and the manifest. */
data class ExportWarning(val code: Code, val detail: String) {
    enum class Code(val wire: String) {
        RunRecordMissing("run_record_missing"),
        TimestampUnknown("timestamp_unknown"),
        AssetMissing("asset_missing"),
        AssetUnreadable("asset_unreadable"),
        AssetTooLarge("asset_too_large"),
        AssetTotalTooLarge("asset_total_too_large"),
    }
}

enum class AssetKind { Image, File, UserScreen }

/** Platform-independent asset source; opened by [ExportAssetReader] on the app side. */
sealed interface AssetRequest {
    data class Workspace(val path: String) : AssetRequest
    data class UserScreen(val screenId: String) : AssetRequest
    data class ContentUri(val uri: String) : AssetRequest
}

/** Metadata only; bytes are not put into the AST. */
data class ExportAsset(
    val id: String,
    val kind: AssetKind,
    val fileName: String,
    val mime: String,
    val sizeBytes: Long,
    val request: AssetRequest,
)

data class QuotedText(val from: QuoteSource, val text: String)

enum class QuoteSource { User, Mika }

data class PageRef(val url: String, val title: String, val selection: String?)

data class ExportFileRef(
    val name: String,
    val sizeBytes: Long,
    val request: AssetRequest,
)

sealed interface AnswerOutcome {
    data object Succeeded : AnswerOutcome
    data class Unverified(val note: String?, val unconfirmed: List<String>) : AnswerOutcome
    data class Failed(val reason: String) : AnswerOutcome
    data class Cancelled(val summary: String?) : AnswerOutcome
}

data class ToolStep(
    val step: Int,
    val note: String?,
    val tool: String?,
    val argsJson: String?,
    val result: String?,
    val isError: Boolean,
    val durationMs: Long,
    val model: String?,
)

sealed interface ExportBlock {
    val id: ExportBlockId

    data class UserMessage(
        override val id: ExportBlockId,
        val text: String,
        val quote: QuotedText?,
        val page: PageRef?,
        val attachments: List<ExportAsset>,
        val screens: List<ExportAsset>,
        val atMs: Long?,
    ) : ExportBlock

    data class SteerMessage(
        override val id: ExportBlockId,
        val text: String,
        val interruptedText: String?,
        val finishedText: String?,
        val assets: List<ExportAsset> = emptyList(),
    ) : ExportBlock

    data class Answer(
        override val id: ExportBlockId,
        val markdown: String,
        val outcome: AnswerOutcome,
        val atMs: Long?,
        val model: String?,
        val toolSteps: List<ToolStep>,
        val files: List<ExportAsset>,
    ) : ExportBlock
}

data class ExportMeta(
    val conversationId: String,
    val title: String,
    val exportedAtMs: Long,
    val appVersion: String,
    val language: String,
)

data class ExportDocument(
    val meta: ExportMeta,
    val blocks: List<ExportBlock>,
    val assets: List<ExportAsset>,
    val warnings: List<ExportWarning> = emptyList(),
)
