package com.wangzan101.mika.voice

import android.os.Debug
import android.os.SystemClock
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.wangzan101.mika.voice.ondevice.OnDeviceBackends
import com.wangzan101.mika.voice.ondevice.OnDeviceEngines
import com.wangzan101.mika.voice.ondevice.OnDeviceLanguage
import com.wangzan101.mika.voice.ondevice.SherpaOnnxBackend
import com.wangzan101.mika.voice.ondevice.VoicePackCatalog
import com.wangzan101.mika.voice.ondevice.VoicePackStore
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * On-device acceptance measurement: for each installed voice pack, record load time, recognition time for 5-second audio, memory, and per-utterance recognition results (scoring is done on the computer).
 * Does not assert accuracy, only outputs data; skipped when there is no test audio, so regular full instrumentation test runs are unaffected.
 *
 * Audio goes in the app's cache directory `cache/stt-eval/` (for debug builds, use `adb shell run-as <package name>` to copy it in from `/data/local/tmp`;
 * files pushed by the shell into external file directories cannot be read by the app):
 * - `utt/<UI language>/<language>/<index>.wav`: per-utterance audio, where `<language>` is the language part of the recognition language tag (e.g. `zh`);
 * - `5s/<language>.wav`: a roughly 5-second clip, used for speed measurement.
 * Results are written to `results-<pack id>.json` in the same directory, and a summary is printed to logcat (tag `OnDeviceAcceptance`).
 *
 * Parameters (`am instrument -e`): `packs` is a comma-separated list of pack ids (default: all installed); `holdMs` is how long to keep recognizing after measurement,
 * so the computer side can use `dumpsys meminfo` to capture memory during recognition (default 0); `runs` is how many times each 5-second clip is recognized (default 3).
 */
@RunWith(AndroidJUnit4::class)
class OnDeviceAcceptanceDeviceTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val args = InstrumentationRegistry.getArguments()

    @Test
    fun measureInstalledPacks() = runBlocking {
        assumeTrue("needs arm64-v8a", SherpaOnnxBackend().abiSupported())
        val root = File(context.cacheDir, "stt-eval")
        assumeTrue("no eval audio in $root", File(root, "utt").isDirectory)
        val backends = OnDeviceBackends()
        val catalog = VoicePackCatalog.load(context, backends::supports)
        val store = VoicePackStore(File(context.filesDir, "voice-models"), assets = context.assets)
        val wanted = args.getString("packs")?.split(',')?.map { it.trim() }?.filter { it.isNotEmpty() }
        val holdMs = args.getString("holdMs")?.toLongOrNull() ?: 0L
        val runs = args.getString("runs")?.toIntOrNull() ?: 3

        for (entry in catalog.packs) {
            if (wanted != null && entry.id !in wanted) continue
            val pack = store.installed(entry)
            if (pack == null) {
                Log.i(TAG, "${entry.id}: not installed")
                continue
            }
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
            val engines = OnDeviceEngines(backends, scope)
            try {
                System.gc()
                val before = memory()
                val t0 = SystemClock.elapsedRealtime()
                val engine = engines.engine(pack)
                val loadMs = SystemClock.elapsedRealtime() - t0
                val loaded = memory()

                val latency = JSONArray()
                File(root, "5s").listFiles().orEmpty().sortedBy { it.name }.forEach { wav ->
                    val lang = wav.nameWithoutExtension
                    if (lang !in entry.languages) return@forEach
                    val pcm = Wav.decode(wav.readBytes())
                    val times = JSONArray()
                    var text = ""
                    repeat(runs) {
                        val t = SystemClock.elapsedRealtime()
                        text = engine.transcribe(pcm, lang)
                        times.put(SystemClock.elapsedRealtime() - t)
                    }
                    latency.put(JSONObject().put("lang", lang).put("audioMs", pcm.size * 1000L / Wav.RATE).put("ms", times).put("text", text))
                    Log.i(TAG, "${entry.id} 5s/$lang ms=$times")
                }
                val afterDecode = memory()

                val rows = JSONArray()
                File(root, "utt").listFiles().orEmpty().sortedBy { it.name }.forEach { tagDir ->
                    val langDir = tagDir.listFiles().orEmpty().firstOrNull { it.isDirectory } ?: return@forEach
                    if (langDir.name !in entry.languages) return@forEach
                    // Same as the adapter: specify the language if it is in the model's language list, otherwise auto
                    val lang = OnDeviceLanguage.pick(langDir.name, entry.languages)
                    langDir.listFiles().orEmpty().sortedBy { it.nameWithoutExtension.toInt() }.forEach { wav ->
                        val pcm = Wav.decode(wav.readBytes())
                        val t = SystemClock.elapsedRealtime()
                        val hyp = engine.transcribe(pcm, lang)
                        rows.put(
                            JSONObject().put("tag", tagDir.name).put("i", wav.nameWithoutExtension.toInt())
                                .put("hyp", hyp).put("ms", SystemClock.elapsedRealtime() - t).put("audioMs", pcm.size * 1000L / Wav.RATE),
                        )
                    }
                }

                var hold: JSONObject? = null
                if (holdMs > 0) {
                    val clip = File(root, "5s").listFiles().orEmpty().sortedBy { it.name }.firstOrNull { it.nameWithoutExtension in entry.languages }
                    if (clip != null) {
                        val pcm = Wav.decode(clip.readBytes())
                        Log.i(TAG, "${entry.id} HOLD start")
                        val end = SystemClock.elapsedRealtime() + holdMs
                        var n = 0
                        var peak = memory()
                        while (SystemClock.elapsedRealtime() < end) {
                            engine.transcribe(pcm, clip.nameWithoutExtension)
                            n++
                            val m = memory()
                            if (m.getLong("pssKb") > peak.getLong("pssKb")) peak = m
                        }
                        Log.i(TAG, "${entry.id} HOLD end")
                        hold = JSONObject().put("decodes", n).put("peak", peak)
                    }
                }

                val out = JSONObject().put("pack", entry.id).put("threads", minOf(Runtime.getRuntime().availableProcessors(), 4))
                    .put("loadMs", loadMs).put("memBefore", before).put("memLoaded", loaded).put("memAfterDecode", afterDecode)
                    .put("latency", latency).put("rows", rows).put("hold", hold)
                File(root, "results-${entry.id}.json").writeText(out.toString(1))
                Log.i(TAG, "${entry.id} load=${loadMs}ms memBefore=$before memLoaded=$loaded rows=${rows.length()}")
            } finally {
                engines.release()
                scope.cancel()
            }
        }
    }

    /** This process's memory: PSS, RSS, native heap (KB), same source as `dumpsys meminfo`. */
    private fun memory(): JSONObject {
        val mi = Debug.MemoryInfo().also(Debug::getMemoryInfo)
        val rssKb = File("/proc/self/status").readLines().firstOrNull { it.startsWith("VmRSS:") }
            ?.split(Regex("\\s+"))?.getOrNull(1)?.toLongOrNull() ?: -1L
        return JSONObject().put("pssKb", mi.totalPss.toLong()).put("rssKb", rssKb)
            .put("nativeHeapKb", mi.getMemoryStat("summary.native-heap")?.toLongOrNull() ?: -1L)
    }

    private companion object {
        const val TAG = "OnDeviceAcceptance"
    }
}
