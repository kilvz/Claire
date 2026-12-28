package com.wangzan101.mika.calls

import com.wangzan101.mika.voice.model.VoiceErrorCategory

/**
 * Reason written into the call record after a realtime voice session fails midway. "Model unavailable" is listed separately (in-app calls show "The selected voice model is unavailable,
 * please choose another model" for the same error); here it likewise points to the voice model, not "check call settings".
 */
internal fun voiceStopReason(kind: RealtimeException.Kind): CallText = when (kind) {
    RealtimeException.Kind.AUTH -> CallMsg.VOICE_AUTH_REJECTED()
    RealtimeException.Kind.RATE_LIMITED -> CallMsg.VOICE_QUOTA_REACHED()
    RealtimeException.Kind.TIMEOUT, RealtimeException.Kind.NETWORK -> CallMsg.VOICE_CONNECTION_UNAVAILABLE()
    RealtimeException.Kind.BACKPRESSURE -> CallMsg.VOICE_BACKPRESSURE()
    RealtimeException.Kind.MODEL_UNAVAILABLE -> CallMsg.VOICE_CONFIG_UNAVAILABLE_MODEL()
    else -> CallMsg.VOICE_SERVICE_STOPPED()
}

internal fun voiceStopReason(category: VoiceErrorCategory): CallText = when (category) {
    VoiceErrorCategory.AUTH_FAILED -> CallMsg.VOICE_AUTH_REJECTED()
    VoiceErrorCategory.RATE_LIMITED -> CallMsg.VOICE_QUOTA_REACHED()
    VoiceErrorCategory.TIMEOUT, VoiceErrorCategory.NETWORK -> CallMsg.VOICE_CONNECTION_UNAVAILABLE()
    VoiceErrorCategory.UNSUPPORTED -> CallMsg.VOICE_CONFIG_UNAVAILABLE_MODEL()
    else -> CallMsg.VOICE_SERVICE_STOPPED()
}

/** Reason the "Test connection" on the call method page failed to connect; "Model unavailable" likewise points to the voice model, not "cannot connect". */
internal fun voiceTestFailure(kind: RealtimeException.Kind): CallText = when (kind) {
    RealtimeException.Kind.AUTH -> CallMsg.VOICE_AUTH_INVALID()
    RealtimeException.Kind.RATE_LIMITED -> CallMsg.VOICE_RATE_LIMITED()
    RealtimeException.Kind.TIMEOUT -> CallMsg.VOICE_TIMEOUT()
    RealtimeException.Kind.MODEL_UNAVAILABLE -> CallMsg.VOICE_CONFIG_UNAVAILABLE_MODEL()
    else -> CallMsg.VOICE_CONNECT_FAILED()
}

internal fun voiceTestFailure(category: VoiceErrorCategory): CallText = when (category) {
    VoiceErrorCategory.AUTH_FAILED -> CallMsg.VOICE_AUTH_INVALID()
    VoiceErrorCategory.RATE_LIMITED -> CallMsg.VOICE_RATE_LIMITED()
    VoiceErrorCategory.TIMEOUT -> CallMsg.VOICE_TIMEOUT()
    VoiceErrorCategory.UNSUPPORTED -> CallMsg.VOICE_CONFIG_UNAVAILABLE_MODEL()
    else -> CallMsg.VOICE_CONNECT_FAILED()
}
