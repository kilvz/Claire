package com.wangzan101.mika.mcp.ui

/** The layers of the MCP server page: [List] is this page's home (the service catalog is also here); the rest are guided connect, service management and custom server. */
internal enum class McpRoute { List, Connect, Manage, Custom }

/**
 * Returns to the previous layer. The top bar's back button and the system back key both follow this table; [List] returns null, meaning back leaves this page.
 * [customFrom] is the level the custom server was entered from (home or service management): back returns there without skipping a layer.
 */
internal fun McpRoute.up(customFrom: McpRoute): McpRoute? = when (this) {
    McpRoute.List -> null
    McpRoute.Connect -> McpRoute.List
    McpRoute.Manage -> McpRoute.List
    McpRoute.Custom -> customFrom
}

/** Provides [com.wangzan101.mika.ui.NavSlide] to determine the depth of the stack or to push it back.*/
internal fun McpRoute.depth(customFrom: McpRoute): Int = when (this) {
    McpRoute.List -> 0
    McpRoute.Connect, McpRoute.Manage -> 1
    McpRoute.Custom -> if (customFrom == McpRoute.List) 1 else 2
}
