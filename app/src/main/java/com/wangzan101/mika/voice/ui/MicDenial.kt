package com.wangzan101.mika.voice.ui

import android.Manifest
import com.wangzan101.mika.ui.components.PermissionDenial

/**
 * Marker that the recording permission was denied (general approach in [PermissionDenial]). Each entry point records it in its own prefs file ([InputBar] hold-to-talk, [Call] call),
 * all with the key `mic_denied`; the file names and key already exist on users' devices and must not change.
 */
internal object MicDenial {
    val InputBar = PermissionDenial("voice_input", "mic_denied", Manifest.permission.RECORD_AUDIO)
    val Call = PermissionDenial("voice_call", "mic_denied", Manifest.permission.RECORD_AUDIO)
}
