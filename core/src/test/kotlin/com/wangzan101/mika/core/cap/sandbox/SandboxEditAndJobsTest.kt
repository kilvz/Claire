package com.wangzan101.mika.core.cap.sandbox

import com.wangzan101.mika.core.tool.Args
import com.wangzan101.mika.core.tool.ToolDef
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.io.PipedInputStream
import java.io.PipedOutputStream
import java.nio.file.Files
import java.nio.file.attribute.PosixFilePermissions

private fun JsonObject.s(k: String) = this[k]!!.jsonPrimitive.content
private fun args(def: ToolDef, b: JsonObjectBuilder.() -> Unit) = Args(def, buildJsonObject(b))

/** Fake long-running process: anything the test writes to [out] is its output; when closed the stream ends, with exit code [code]. */
private class FakeProcess(private val code: Int = 0) : SandboxProcess {
    val out = PipedOutputStream()
    private val inStream = PipedInputStream(out, 1 shl 16)
    private val err = PipedOutputStream()
    private val errIn = PipedInputStream(err)
    @Volatile var closed = false
    override val stdin: OutputStream = OutputStream.nullOutputStream()
    override val stdout: InputStream get() = inStream
    override val stderr: InputStream get() = errIn
    fun exit() { out.close(); err.close() }
    override fun awaitExit(timeoutMs: Long): Int? = code
    override fun close() { closed = true; runCatching { exit() } }
}

class SandboxEditAndJobsTest {
    private val sb = FakeSandbox()
    private val tools = SandboxTools(sb, { "t" }, false)
    private val ws get() = sb.workspaceDir("t")

    @Test fun editFileNeedsExactMatchCount() = runTest {
        val f = File(ws, "a.txt").apply { writeText("x = 1\ny = 1\n") }
        val twice = tools.run { w, _ -> editFile(args(EditFile.def) { put("path", "a.txt"); put("old", "= 1"); put("new", "= 2") }, w) }.content
        assertEquals("match_count_mismatch", twice.s("error"))
        assertEquals("2", twice.s("matches"))
        assertEquals("x = 1\ny = 1\n", f.readText())
        val missing = tools.run { w, _ -> editFile(args(EditFile.def) { put("path", "a.txt"); put("old", "z"); put("new", "q") }, w) }.content
        assertEquals("0", missing.s("matches"))

        val one = tools.run { w, _ -> editFile(args(EditFile.def) { put("path", "a.txt"); put("old", "y = 1"); put("new", "y = 3") }, w) }.content
        assertEquals("true", one.s("ok"))
        assertEquals("x = 1\ny = 3\n", f.readText())
        assertEquals(FolderFiles.hash(f.readBytes()), one.s("sha256"))
        tools.run { w, _ -> editFile(args(EditFile.def) { put("path", "a.txt"); put("old", "1"); put("new", "9"); put("count", 1) }, w) }
        assertEquals("x = 9\ny = 3\n", f.readText())
    }

    @Test fun staleShaIsRefusedAndLinesRead() = runTest {
        val f = File(ws, "b.txt").apply { writeText("one\ntwo\nthree\n") }
        val read = tools.run { w, _ -> readFile(args(ReadFile.def) { put("path", "b.txt"); put("startLine", 2); put("lineCount", 1) }, w) }.content
        assertEquals("two\n", read.s("content"))
        assertEquals("3", read.s("totalLines"))
        assertEquals("3", read.s("nextLine"))
        val sha = read.s("sha256")
        // Reading in byte mode also returns the same sha256
        assertEquals(sha, tools.run { w, _ -> readFile(args(ReadFile.def) { put("path", "b.txt") }, w) }.content.s("sha256"))

        f.writeText("changed\n")
        val w1 = tools.run { w, _ -> writeFile(args(WriteFile.def) { put("path", "b.txt"); put("content", "new"); put("expectedSha256", sha) }, w) }.content
        assertEquals("file_changed", w1.s("error"))
        val e1 = tools.run { w, _ -> editFile(args(EditFile.def) { put("path", "b.txt"); put("old", "changed"); put("new", "x"); put("expectedSha256", sha) }, w) }.content
        assertEquals("file_changed", e1.s("error"))
        assertEquals("changed\n", f.readText())
        // Old usage without expectedSha256 still works as before
        val plain = tools.run { w, _ -> writeFile(args(WriteFile.def) { put("path", "b.txt"); put("content", "new") }, w) }.content
        assertEquals("true", plain.s("ok"))
        assertEquals("new", f.readText())
    }

    @Test fun writeFileAndEditFileKeepTheFileMode() = runTest {
        val f = File(ws, "run.sh").apply { writeText("#!/bin/sh\n") }
        Files.setPosixFilePermissions(f.toPath(), PosixFilePermissions.fromString("rwxr-xr-x"))
        val w = tools.run { w, _ -> writeFile(args(WriteFile.def) { put("path", "run.sh"); put("content", "#!/bin/sh\necho one\n") }, w) }.content
        assertEquals("true", w.s("ok"))
        assertEquals("#!/bin/sh\necho one\n", f.readText())
        assertEquals("rwxr-xr-x", PosixFilePermissions.toString(Files.getPosixFilePermissions(f.toPath())))
        val e = tools.run { w, _ -> editFile(args(EditFile.def) { put("path", "run.sh"); put("old", "one"); put("new", "two") }, w) }.content
        assertEquals("true", e.s("ok"))
        assertEquals("#!/bin/sh\necho two\n", f.readText())
        assertEquals("rwxr-xr-x", PosixFilePermissions.toString(Files.getPosixFilePermissions(f.toPath())))
    }

    @Test fun listFilesShowsEntries() = runTest {
        File(ws, "d/e").mkdirs()
        File(ws, "d/e/x.csv").writeText("1,2")
        File(ws, "top.txt").writeText("hi")
        val flat = tools.run { w, _ -> listFiles(args(ListFiles.def) {}, w) }.content["entries"]!!.jsonArray.map { it.jsonObject }
        assertEquals(listOf("/workspace/d", "/workspace/top.txt"), flat.map { it.s("path") })
        assertEquals("dir", flat[0].s("type"))
        assertEquals("2", flat[1].s("size"))
        val deep = tools.run { w, _ -> listFiles(args(ListFiles.def) { put("recursive", true); put("glob", "*.csv") }, w) }.content
        assertEquals(listOf("/workspace/d/e/x.csv"), deep["entries"]!!.jsonArray.map { it.jsonObject.s("path") })
    }

    @Test fun listFilesGlobDoubleStarMatchesZeroDirectories() = runTest {
        File(ws, "d/e").mkdirs()
        File(ws, "d/e/x.csv").writeText("1,2")
        File(ws, "top.csv").writeText("3,4")
        File(ws, "a/x").mkdirs()
        File(ws, "a/b.txt").writeText("b")
        File(ws, "a/x/b.txt").writeText("b")
        suspend fun list(glob: String, recursive: Boolean = true) =
            tools.run { w, _ -> listFiles(args(ListFiles.def) { put("recursive", recursive); put("glob", glob) }, w) }
                .content["entries"]!!.jsonArray.map { it.jsonObject.s("path") }
        // Patterns without "/" still match by file name; ones with a directory prefix won't match the parent level
        assertEquals(listOf("/workspace/d/e/x.csv", "/workspace/top.csv"), list("*.csv"))
        assertEquals(listOf("/workspace/top.csv"), list("*.csv", recursive = false))
        assertEquals(listOf("/workspace/d/e/x.csv"), list("d/**/*.csv"))
        // "**/" inside {} works as before
        assertEquals(listOf("/workspace/a/b.txt", "/workspace/d/e/x.csv"), list("{d/**/*.csv,a/*.txt}"))
        assertEquals(listOf("/workspace/d/e/x.csv", "/workspace/top.csv"), list("**/*.csv"))
        assertEquals(listOf("/workspace/a/b.txt", "/workspace/a/x/b.txt"), list("a/**/b.txt"))
        assertEquals(listOf("/workspace/a/b.txt", "/workspace/a/x/b.txt"), list("**/a/**/b.txt"))
        assertEquals(listOf("/workspace/d/e/x.csv", "/workspace/top.csv"), list("**/**/*.{csv,md}"))
        // How deep it traverses is still decided by recursive
        assertEquals(listOf("/workspace/top.csv"), list("**/*.csv", recursive = false))
    }

    @Test fun searchFilesGlobDoubleStarMatchesZeroDirectories() = runTest {
        File(ws, "d/e").mkdirs()
        File(ws, "d/e/x.csv").writeText("hit")
        File(ws, "top.csv").writeText("hit")
        File(ws, "top.txt").writeText("hit")
        suspend fun search(glob: String) =
            tools.run { w, _ -> searchFiles(args(SearchFiles.def) { put("pattern", "hit"); put("glob", glob) }, w) }
                .content["matches"]!!.jsonArray.map { it.jsonObject.s("file") }.sorted()
        assertEquals(listOf("/workspace/d/e/x.csv", "/workspace/top.csv"), search("*.csv"))
        assertEquals(listOf("/workspace/d/e/x.csv", "/workspace/top.csv"), search("**/*.csv"))
    }

    @Test fun backgroundJobLifecycle() = runTest {
        val procs = mutableListOf<FakeProcess>()
        val port = object : SandboxPort by sb {
            override suspend fun openProcess(workspace: String, argv: List<String>, cwd: String?, environment: Map<String, String>): SandboxProcess =
                FakeProcess(code = 3).also { procs += it }
        }
        val t = SandboxTools(port, { "t" }, false)
        val started = t.run { w, _ -> runCommand(args(RunCommand.def) { put("command", "serve"); put("background", true) }, w) }.content
        val id = started.s("jobId")
        assertEquals("running", started.s("status"))
        assertTrue(sb.runs.isEmpty())

        procs[0].out.write("hello\n".toByteArray()); procs[0].out.flush()
        val o1 = t.jobOutput(args(JobOutput.def) { put("jobId", id); put("waitSec", 5) }).content
        assertEquals("hello\n", o1.s("output"))
        assertEquals("false", o1.s("eof"))

        procs[0].out.write("bye".toByteArray()); procs[0].exit()
        val o2 = t.jobOutput(args(JobOutput.def) { put("jobId", id); put("offset", o1.s("nextOffset").toInt()); put("waitSec", 5) }).content
        assertEquals("bye", o2.s("output"))
        var status = t.jobStatus(args(JobStatus.def) { put("jobId", id) }).content
        // The reader thread only records exit after it sees EOF; we wait for that to happen instead of giving it a 1-second wall-clock budget (which a busy machine can exceed)
        val deadline = System.nanoTime() + 10_000_000_000L
        while (status.s("status") == "running" && System.nanoTime() < deadline) { Thread.sleep(20); status = t.jobStatus(args(JobStatus.def) { put("jobId", id) }).content }
        assertEquals("exited", status.s("status"))
        assertEquals("3", status.s("exitCode"))

        // At most MAX_JOBS run concurrently; all are stopped when the task ends
        repeat(MAX_JOBS) { t.run { w, _ -> runCommand(args(RunCommand.def) { put("command", "sleep $it"); put("background", true) }, w) } }
        val over = t.run { w, _ -> runCommand(args(RunCommand.def) { put("command", "one more"); put("background", true) }, w) }.content
        assertEquals("too_many_jobs", over.s("error"))
        val stop = t.jobStop(args(JobStop.def) { put("jobId", "job2") }).content
        assertEquals("true", stop.s("ok"))
        assertTrue(procs[1].closed)
        t.jobs.stopAll()
        assertTrue(procs.all { it.closed })
    }
}
