package com.wangzan101.mika.channel

import com.wangzan101.mika.R
import com.wangzan101.mika.core.agent.AttachmentLines
import com.wangzan101.mika.core.run.ChannelCommands
import com.wangzan101.mika.core.run.ChannelInput
import com.wangzan101.mika.core.run.ChannelInputSink
import com.wangzan101.mika.core.run.ChannelPeer
import com.wangzan101.mika.core.run.Delivery
import com.wangzan101.mika.i18n.tr
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/** There is a message in the channel's inbox that has been noted but not yet confirmed. The archives of each channel share this record.*/
@Serializable
data class PendingChannelMessage(
    val messageId: String,
    val peer: ChannelPeer,
    val text: String,
    val replyToAskId: String? = null,
    /**
   * Only reply one prompt ([text] is the prompt), can't afford the task: the picture is confiscated, the message type is not supported ([ChannelInbox.isUnsupported])。
   * Cannot allow missions to run with missing attachments. Keep the old fields in the archive name。
     */
    @SerialName("imageFailure") val noticeOnly: Boolean = false,
    /** Null identifies journal records written before image replies were marked explicitly. */
    val requireMatchingAsk: Boolean? = null,
    /**
     * The message that starts the task also carries attachments that can't be received (images and files mixed in one message, images still start the task as usual): reply this line separately before handing over the task.
     * Persisted together with this record, and replayed together with the task on redelivery.
     */
    val alsoNotice: String? = null,
)

/**
 * One normalized inbound message. Each channel only maps its protocol message into it (who sent it, body, what it carries); whether to accept it and how to record it is decided by [ChannelInbox.plan].
 */
data class InboundMessage(
    val messageId: String,
    val peer: ChannelPeer,
    /** Prompt body: @Claire already stripped in groups, quoted text already spliced in the channel's own way. */
    val text: String,
    /** This message itself carries images. */
    val ownImages: Boolean,
    /** Carries attachments other than images that Claire can't receive (files, voice, video...). */
    val otherAttachments: Boolean,
    /** No images of its own, but the quoted (replied-to) message has images to bring along. */
    val quotedImages: Boolean = false,
    /** The user quoted-replied to a message (in Slack, replying in the message thread). */
    val quotesMessage: Boolean = false,
)

/** How an inbound message is accepted; see [ChannelInbox.plan]. */
sealed interface InboundPlan {
    /** Record this one directly: notice-only, or a text-only task. */
    data class Journal(val entry: PendingChannelMessage) : InboundPlan
    /** First collect the images into the workspace, then use [ChannelInbox.withImages] to get the entry to record; if they can't be collected, record [ChannelInbox.notice]. */
    data class Images(val askId: String?, val alsoNotice: String?) : InboundPlan
}

/**
 * Common rules for receiving messages on remote channels; WeChat, Telegram, Discord and Slack all follow them ([plan]):
 *- When the task is waiting for the user to answer, the new message will carry the question number, so that the gateway will treat it as an answer instead of a new task.;
 *- A pure "stop" without a quote reply without a number will stop the entire line;
 *- If the question in a message with a picture is changed before or after receiving the picture, you will only confirm the acceptance and do not reply. Answer;
 * - Messages whose images can't be collected or whose type is unsupported ([isUnsupported]) only get a [Delivery.Notice] acknowledgement and start no task;
 * - When images and other attachments are mixed in one message, images start the task as usual, and the ones that can't be received get a separate notice ([PendingChannelMessage.alsoNotice]).
 *
 * Each channel hands messages here only after confirming it's the bound owner (or the side of a group chat the group switch allows); other people's messages are still ignored in the channel.
 * In a group, each speaker has their own line (see ChannelPeer.group); question numbers, stop and cancel stay on their own line and never touch other people's tasks.
 */
class ChannelInbox(
    private val channelId: String,
    private val activeAsk: (String) -> Delivery.Ask?,
    private val reportNotice: suspend (ChannelPeer, Delivery.Notice) -> Unit,
) {
    /** This line is waiting for the question number entered by the user; confirmation questions are not counted (remote channels do not confirm).*/
    fun inputAskId(threadId: String): String? =
        activeAsk(threadId)?.takeIf { it.kind == Delivery.Ask.Kind.Input }?.askId

    /** The question number that should be included in a plain text message. [quotesMessage]: Whether the user quoted a message in reply.*/
    fun textReplyTo(askId: String?, text: String, quotesMessage: Boolean): String? =
        askId.takeUnless { !quotesMessage && ChannelCommands.isStop(text) }

    /**
   * Messages that Claire cannot receive: Attachments that are not pictures, such as files, voices, videos, or have neither words nor pictures (stickers, locations...)。
     * [text] is the prompt body assembled by the channel (including quotes); [hasImages] whether it carries images (quoted images count too, only used to tell whether there is content);
     * [otherAttachments] whether it carries other attachments.
     */
    fun isUnsupported(text: String, hasImages: Boolean, otherAttachments: Boolean): Boolean =
        otherAttachments || (text.isBlank() && !hasImages)

    /** The unsupported message is returned to the owner by pressing the current language of the App.*/
    fun unsupportedText(): String = tr(R.string.channel_unsupported_message)

    /**
     * The verdict used by [plan]: when [unsupported] is true the whole message only gets a notice and starts no task;
     * otherwise [alsoNotice] is the line to reply separately before handing over the task: when images and other attachments are mixed in one message, don't let the unreceivable ones drag the images down with them,
     * the images still start the task as usual (same as a video mixed into a Telegram album).
     *
     * Only the message's own images ([ownImages]) can let unreceivable attachments slide; quoted images ([quotedImages]) only count when this message could start a task anyway,
     * brought in as context: replying to a message with an image while sending only a file still gets just a notice, and doesn't use the quoted image to start a task the user didn't ask for.
     */
    fun verdict(text: String, ownImages: Boolean, otherAttachments: Boolean, quotedImages: Boolean = false): Pair<Boolean, String?> =
        if (ownImages) false to if (otherAttachments) unsupportedText() else null
        else isUnsupported(text, hasImages = quotedImages, otherAttachments) to null

    /**
     * How this message is accepted, the same verdict for all four channels: unreceivable ones only get a notice; those without images are recorded as text; those with images (own or quoted) collect images first.
     * [askId] is the question this thread was waiting on at the moment the message arrived (in Slack, recorded when the event was persisted).
     */
    fun plan(message: InboundMessage, askId: String? = inputAskId(message.peer.threadId)): InboundPlan {
        val (unsupported, alsoNotice) = verdict(message.text, message.ownImages, message.otherAttachments, message.quotedImages)
        return when {
            unsupported -> InboundPlan.Journal(notice(message.messageId, message.peer, unsupportedText()))
            message.ownImages || message.quotedImages -> InboundPlan.Images(askId, alsoNotice)
            else -> InboundPlan.Journal(textEntry(message, askId))
        }
    }

    /** The entry that only replies [text] and starts no task. */
    fun notice(messageId: String, peer: ChannelPeer, text: String) =
        PendingChannelMessage(messageId, peer, text, noticeOnly = true)

    /** The text-only entry: carries the question number while a question is open; a bare "stop" without a quoted message doesn't. */
    fun textEntry(message: InboundMessage, askId: String?) = PendingChannelMessage(
        message.messageId, message.peer, message.text,
        replyToAskId = textReplyTo(askId, message.text, message.quotesMessage),
        requireMatchingAsk = false,
    )

    /**
     * Images collected ([files]: workspace path and byte count), get the entry with the attachment lines.
     * Null if the question changed while collecting images: this is no longer an answer to that question, the channel only acknowledges receipt and doesn't record it.
     */
    fun withImages(message: InboundMessage, plan: InboundPlan.Images, files: List<Pair<String, Long>>): PendingChannelMessage? {
        if (plan.askId != null && inputAskId(message.peer.threadId) != plan.askId) return null
        return PendingChannelMessage(
            message.messageId, message.peer, AttachmentLines.composeBytes(message.text, files),
            replyToAskId = plan.askId,
            requireMatchingAsk = plan.askId != null,
            alsoNotice = plan.alsoNotice,
        )
    }

    suspend fun dispatch(
        pending: PendingChannelMessage,
        sink: ChannelInputSink,
        acknowledge: () -> Unit,
        requireMatchingAsk: Boolean = pending.requireMatchingAsk ?: false,
    ) {
        if (pending.noticeOnly) {
            val notice = Delivery.Notice(
                "$channelId:notice:${pending.peer.threadId}:${pending.messageId}",
                pending.peer.threadId,
                pending.text,
            )
            reportNotice(pending.peer, notice)
            acknowledge()
        } else {
            // Reply with the notice first, then hand off the task, same order as the notice-only path
            pending.alsoNotice?.let {
                reportNotice(pending.peer, Delivery.Notice(
                    "$channelId:notice:${pending.peer.threadId}:${pending.messageId}:attachments", pending.peer.threadId, it,
                ))
            }
            sink.receive(ChannelInput.Text(pending.peer, pending.messageId, pending.text, pending.replyToAskId, requireMatchingAsk))
        }
    }
}
