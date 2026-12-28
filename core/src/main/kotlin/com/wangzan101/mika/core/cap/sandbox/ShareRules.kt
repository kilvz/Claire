package com.wangzan101.mika.core.cap.sandbox

import java.io.File
import java.nio.file.Files
import java.nio.file.LinkOption
import com.wangzan101.mika.core.workspace.FileNames
import com.wangzan101.mika.core.workspace.SandboxError
import com.wangzan101.mika.core.workspace.SandboxPaths

/** Rules for saving to "Downloads/Claire"; shared by the share_file tool and `mika share` inside the sandbox, both equally strict. */
object ShareRules {
    const val MAX_BYTES = 100L shl 20

    /**
     * [path] is a sandbox path (relative paths are based on /workspace) and must be inside the workspace, resolved through [SandboxPort.hostPath] (link escapes become null),
     * a regular file (symlinks are not followed), and at most 100 MB; [name] defaults to the file's own name and must be a single file name without control characters.
     * Returns the host file and the save name; throws [SandboxError] when the rules are not met.
     */
    fun check(sandbox: SandboxPort, workspace: String, path: String, name: String?): Pair<File, String> {
        val p = SandboxPaths.normalize(path)?.takeIf(SandboxPaths::isWritable)
            ?: throw SandboxError("path_outside_workspace", "Only files inside /workspace can be shared.", recoverable = true)
        val f = sandbox.hostPath(workspace, p, forWrite = true)
            ?: throw SandboxError("path_outside_workspace", "Only files inside /workspace can be shared; links that lead outside are refused.", recoverable = true)
        val given = name?.trim() ?: f.name
        if (!plainName(given)) throw SandboxError("invalid_arguments", "name: must be a plain file name without control characters", recoverable = true)
        val saveAs = FileNames.fit(given)
        val hp = f.toPath()
        if (!Files.exists(hp, LinkOption.NOFOLLOW_LINKS)) throw SandboxError("file_not_found", "$p does not exist.", recoverable = true)
        if (!Files.isRegularFile(hp, LinkOption.NOFOLLOW_LINKS)) throw SandboxError("not_a_file", "$p is not a regular file.", recoverable = true)
        val size = Files.size(hp)
        if (size > MAX_BYTES) throw SandboxError("file_too_large", "$p is ${size shr 20} MB; at most 100 MB can be shared.", recoverable = true)
        return f to saveAs
    }

    fun plainName(n: String): Boolean = SandboxPaths.plainName(n)
}
