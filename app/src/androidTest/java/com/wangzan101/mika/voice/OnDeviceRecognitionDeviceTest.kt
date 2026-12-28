package com.wangzan101.mika.voice

import android.os.SystemClock
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.wangzan101.mika.voice.ondevice.OnDeviceBackends
import com.wangzan101.mika.voice.ondevice.OnDeviceEngines
import com.wangzan101.mika.voice.ondevice.SherpaOnnxBackend
import com.wangzan101.mika.voice.ondevice.VoicePackCatalog
import com.wangzan101.mika.voice.ondevice.VoicePackStore
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * On a real device: use the real sherpa-onnx and SenseVoice voice pack to recognize a bundled 3-second-plus English recording (`assets/ondevice/en-weather.wav`,
 * synthesized by macOS `say`: "Hello, the weather is really nice today. Let's go for a walk.", 16 kHz mono 16-bit),
 * and record the load and recognition times (logcat tag `OnDeviceSttTest`).
 *
 * The voice pack is not installed with the test; skip if it is missing (assumeTrue). How to install: download SenseVoice Small from the App's voice pack screen,
 * or manually place it into the debug build's install directory `files/voice-models/sensevoice-small-int8/<version from the manifest>/` (determined by [VoicePackStore]),
 * file names and sizes must match catalog.json, and the license file `LICENSE` must also be present, otherwise [VoicePackStore.installed] won't recognize it
 * (when built with `-PdevInstall` the package name is `com.wangzan101.mika.dev`):
 * ```
 * adb push model.int8.onnx tokens.txt LICENSE /data/local/tmp/sv/
 * adb shell run-as com.wangzan101.mika mkdir -p files/voice-models/sensevoice-small-int8/1
 * adb shell run-as com.wangzan101.mika cp /data/local/tmp/sv/model.int8.onnx /data/local/tmp/sv/tokens.txt \
 *     /data/local/tmp/sv/LICENSE files/voice-models/sensevoice-small-int8/1/
 * ```
 * Non-arm64 devices are also skipped (this backend only ships arm64-v8a libraries).
 */
@RunWith(AndroidJUnit4::class)
class OnDeviceRecognitionDeviceTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext

    @Test
    fun transcribesFixture() = runBlocking {
        assumeTrue("needs arm64-v8a", SherpaOnnxBackend().abiSupported())
        val backends = OnDeviceBackends()
        val entry = VoicePackCatalog.load(context, backends::supports).entry(PACK)!!
        val store = VoicePackStore(File(context.filesDir, "voice-models"), assets = context.assets)
        val pack = store.installed(entry)
        assumeTrue("voice pack ${entry.id} v${entry.version} not installed (${store.status(entry)})", pack != null)

        val wav = InstrumentationRegistry.getInstrumentation().context.assets.open(FIXTURE).use { it.readBytes() }
        val pcm = Wav.decode(wav)
        val audioMs = pcm.size * 1000L / Wav.RATE
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val engines = OnDeviceEngines(backends, scope)
        try {
            val t0 = SystemClock.elapsedRealtime()
            val engine = engines.engine(pack!!)
            val loadMs = SystemClock.elapsedRealtime() - t0

            val t1 = SystemClock.elapsedRealtime()
            val forced = engine.transcribe(pcm, "en")
            val decodeMs = SystemClock.elapsedRealtime() - t1

            val t2 = SystemClock.elapsedRealtime()
            val auto = engine.transcribe(pcm, null)
            val autoMs = SystemClock.elapsedRealtime() - t2

            Log.i(TAG, "audio=${audioMs}ms load=${loadMs}ms decode(en)=${decodeMs}ms decode(auto)=${autoMs}ms en='$forced' auto='$auto'")
            assertTrue(forced, forced.lowercase().contains("weather"))
            assertTrue(auto, auto.lowercase().contains("weather"))
        } finally {
            engines.release()
            scope.cancel()
        }
    }

    private companion object {
        const val TAG = "OnDeviceSttTest"
        const val PACK = "sensevoice-small-int8"
        const val FIXTURE = "ondevice/en-weather.wav"
    }
}
