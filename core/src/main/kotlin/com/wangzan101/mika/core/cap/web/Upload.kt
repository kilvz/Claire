package com.wangzan101.mika.core.cap.web

import com.wangzan101.mika.core.safety.gate.GateTarget
import com.wangzan101.mika.core.prompt.Feedback
import com.wangzan101.mika.core.prompt.Prompts
import com.wangzan101.mika.core.tool.Args
import com.wangzan101.mika.core.tool.Risk
import com.wangzan101.mika.core.tool.ToolContext
import com.wangzan101.mika.core.tool.ToolDef
import com.wangzan101.mika.core.tool.ToolExecution
import com.wangzan101.mika.core.tool.Verb
import com.wangzan101.mika.core.tool.fail
import com.wangzan101.mika.core.tool.str
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put
import com.wangzan101.mika.core.workspace.WorkspacePathCheck
import com.wangzan101.mika.core.screen.uistate.action
import com.wangzan101.mika.core.screen.uistate.withPortRef

/**
 * 把工作区里的文件交给页面上的文件控件;要点文件控件,和点击一样判不可逆。
 * 做法是真实点一下、接住页面弹出的文件选择框,所以点的可以是文件输入框本身(role file),也可以是页面自己做的「选择文件」按钮
 * (常见写法把真正的输入框藏起来,读屏里没有它);点了没弹出选择框时端口报 upload_not_opened。
 */
internal object Upload : WebTool {
    override val verb = Verb.Upload
    override val label = "Upload file"
    override val risk = Risk.External
    override val gateTarget = GateTarget.FileControl
    override val logged = true
    override val wideTarget = true
    override val def = ToolDef("web_upload",
        Prompts.tool("web_upload", "max_files" to UPLOAD_MAX_FILES, "workspace" to WORKSPACE_PREFIX),
        mapOf(
            "ref" to str("ref of the file input (role file) or of the page's own button for choosing files, from the latest web_observe/web_list_elements."),
            "snapshotId" to str("snapshotId of that web_observe/web_list_elements result."),
            "paths" to buildJsonObject {
                put("type", "array"); put("description", "1-$UPLOAD_MAX_FILES workspace paths, e.g. /workspace/inbox/photo.jpg.")
                put("minItems", 1); put("maxItems", UPLOAD_MAX_FILES); put("items", buildJsonObject { put("type", "string") })
            },
        ), listOf("ref", "snapshotId", "paths"))

    override suspend fun execute(a: Args, ctx: ToolContext): ToolExecution {
        val ref = a.ref()!!
        val paths = a.strList("paths", 1, UPLOAD_MAX_FILES)!!.map(String::trim)
        // Without a workspace check wired in, everything counts as outside: better not to upload at all than to hand files from outside the workspace to the page
        val pathCheck = ctx.workspacePath ?: { WorkspacePathCheck.Outside }
        for (p in paths) {
            val check = if (!workspaceShaped(p)) WorkspacePathCheck.Outside else pathCheck(p)
            when (check) {
                WorkspacePathCheck.Outside -> return fail("path_outside_workspace",
                    Feedback.format("upload.outside", "path" to p, "workspace" to WORKSPACE_PREFIX))
                WorkspacePathCheck.NotFound -> return fail("file_not_found", Feedback.format("upload.not_found", "path" to p))
                WorkspacePathCheck.Ok -> Unit
            }
        }
        //When stable numbering is on, the number in the model's hand must first be changed back to the port number and port screen; the reason for expiration is handed over to the unified ref_expired as it is.
        return ctx.withPortRef(ref) { r -> ctx.action(ctx.web!!.upload(r!!.first, r.second, paths)) }
    }

    /** A path under /workspace/ with no . or .. segments and no consecutive slashes; anything else is left to the app side to normalize and judge. */
    private fun workspaceShaped(p: String): Boolean {
        if (!p.startsWith(WORKSPACE_PREFIX) || "//" in p) return false
        return p.removePrefix(WORKSPACE_PREFIX).split('/').none { it == "." || it == ".." || it.isEmpty() }
    }

    override fun logTarget(o: JsonObject, r: ToolExecution, ctx: ToolContext) =
        (o["paths"] as? JsonArray)?.joinToString(", ") { (it as? JsonPrimitive)?.contentOrNull.orEmpty() }
}
