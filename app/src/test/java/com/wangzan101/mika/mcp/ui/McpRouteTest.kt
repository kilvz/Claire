package com.wangzan101.mika.mcp.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Back navigation inside the MCP server page: each press goes up one level, and only the home page leaves this page; a custom server returns to the level it was opened from. */
class McpRouteTest {
    @Test
    fun backGoesUpOneLevelAtATime() {
        assertNull(McpRoute.List.up(McpRoute.List))
        assertEquals(McpRoute.List, McpRoute.Connect.up(McpRoute.List))
        assertEquals(McpRoute.List, McpRoute.Manage.up(McpRoute.List))
    }

    @Test
    fun customServerReturnsToWhereItWasOpened() {
        assertEquals(McpRoute.List, McpRoute.Custom.up(McpRoute.List))
        // When editing from the service management page, editing is non-null and the caller passes Manage
        assertEquals(McpRoute.Manage, McpRoute.Custom.up(McpRoute.Manage))
    }

    @Test
    fun depthReflectsHierarchy() {
        assertEquals(0, McpRoute.List.depth(McpRoute.List))
        assertEquals(1, McpRoute.Connect.depth(McpRoute.List))
        assertEquals(1, McpRoute.Manage.depth(McpRoute.List))
        assertEquals(1, McpRoute.Custom.depth(McpRoute.List))
        assertEquals(2, McpRoute.Custom.depth(McpRoute.Manage))
    }
}
