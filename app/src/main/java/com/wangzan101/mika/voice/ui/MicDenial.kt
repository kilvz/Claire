package com.wangzan101.mika.voice.ui

import android.Manifest
import com.wangzan101.mika.ui.components.PermissionDenial

/**
 * 录音权限被拒过的记号（通用做法见 [PermissionDenial]）。各入口记在自己的 prefs 文件里([InputBar] 按住说话、[Call] 通话),
 * all with the key `mic_denied`; the file names and key already exist on users' devices and must not change.
 */
internal object MicDenial {
    val InputBar = PermissionDenial("voice_input", "mic_denied", Manifest.permission.RECORD_AUDIO)
    val Call = PermissionDenial("voice_call", "mic_denied", Manifest.permission.RECORD_AUDIO)
}
