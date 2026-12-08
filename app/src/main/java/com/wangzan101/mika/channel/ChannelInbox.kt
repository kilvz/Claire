package com.wangzan101.mika.channel

import com.wangzan101.mika.R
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
)

/**
 *General rules for receiving messages through remote channels, click here for WeChat, Telegram, and Discord:
 *- When the task is waiting for the user to answer, the new message will carry the question number, so that the gateway will treat it as an answer instead of a new task.;
 *- A pure "stop" without a quote reply without a number will stop the entire line;
 *- If the question in a message with a picture is changed before or after receiving the picture, you will only confirm the acceptance and do not reply. Answer;
 *- If the picture cannot be received and the message type is not supported ([isUnsupported]), only one [Delivery.Notice] message will be returned. Please confirm again and no further action will be taken.。
 *
 *Each channel will only hand over the message here after confirming that it is the bound owner. Other people's messages will still be ignored in the channel. Omitted。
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
   * Messages that Mika cannot receive: Attachments that are not pictures, such as files, voices, videos, or have neither words nor pictures (stickers, locations...)。
   * [text] is the text of the prompt word spelled out by the channel (including quotes); [hasImages] with or without pictures; [otherAttachments] with or without other attachments。
     */
    fun isUnsupported(text: String, hasImages: Boolean, otherAttachments: Boolean): Boolean =
        otherAttachments || (text.isBlank() && !hasImages)

    /** The unsupported message is returned to the owner by pressing the current language of the App.*/
    fun unsupportedText(): String = tr(R.string.channel_unsupported_message)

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
            sink.receive(ChannelInput.Text(pending.peer, pending.messageId, pending.text, pending.replyToAskId, requireMatchingAsk))
        }
    }
}
