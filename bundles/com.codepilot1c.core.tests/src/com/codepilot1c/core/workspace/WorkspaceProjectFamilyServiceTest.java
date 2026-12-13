// SPDX-License-Identifier: AGPL-3.0-only
package com.codepilot1c.core.workspace;

import static org.junit.Assert.*;

import java.util.List;
import java.util.Map;

import org.junit.Test;
import com.codepilot1c.core.mcp.host.McpReadiness;

import com.codepilot1c.core.workspace.WorkspaceProjectFamilyService.Project;

public class WorkspaceProjectFamilyServiceTest {
    @Test
    public void scopedHealthNeedsEveryDependencyButNotAnUnrelatedBuilder() {
        var parent = new com.codepilot1c.core.mcp.host.ProjectReadiness("base", "ready");
        var child = new com.codepilot1c.core.mcp.host.ProjectReadiness("extension", "ready");
        var other = new com.codepilot1c.core.mcp.host.ProjectReadiness("unrelated", "building");
        var states = List.of(parent, child, other);
        var global = McpReadiness.starting(McpReadiness.PENDING_PROJECTS, states);
        assertFalse(global.ready());
        assertTrue(global.forFamily(List.of("base", "extension")).ready());
        assertFalse(global.forFamily(List.of("unrelated", "extension")).ready());
        assertFalse(global.forFamily(List.of("absent", "extension")).ready());
        assertFalse(global.forFamily(List.of()).ready());
        assertFalse(McpReadiness.starting("edtServices: starting", states)
                .forFamily(List.of("base", "extension")).ready());
        assertFalse(McpReadiness.notReady("degraded", states).forFamily(List.of("base")).ready());
        assertFalse(McpReadiness.available(List.of(parent, parent)).forFamily(List.of("base")).ready());
        assertFalse(global.ready());
    }

    @Test
    public void opensDependenciesBeforeExtensionsAndClosesThePreviousFamilyInReverse() {
        var projects = Map.of("newBase", project("newBase", false), "newExtension", project("newExtension", false, "newBase"),
                "tests", project("tests", false, "newExtension"), "oldBase", project("oldBase", true),
                "oldExtension", project("oldExtension", true, "oldBase"));
        var result = WorkspaceProjectFamilyService.plan(List.of("tests"), projects, List.of());
        assertEquals(List.of("newBase", "newExtension", "tests"), result.openOrder());
        assertEquals(List.of("oldExtension", "oldBase"), result.closeOrder());
    }

    @Test
    public void sharedOpenBaseIsRetainedAndPreviewIsBoundToWorkspaceState() {
        var projects = new java.util.HashMap<>(Map.of("base", project("base", true),
                "one", project("one", true, "base"), "two", project("two", false, "base")));
        var original = WorkspaceProjectFamilyService.plan(List.of("two"), projects, List.of());
        assertEquals(List.of("two"), original.openOrder());
        assertEquals(List.of("one"), original.closeOrder());
        projects.put("two", project("two", true, "base"));
        var changed = WorkspaceProjectFamilyService.plan(List.of("two"), projects, List.of());
        assertNotEquals(original.planSha256(), changed.planSha256());
    }

    @Test
    public void refusesMissingDependenciesAndCyclesBeforeSwitching() {
        assertThrows(IllegalStateException.class, () -> WorkspaceProjectFamilyService.plan(List.of("extension"),
                Map.of("extension", project("extension", false, "missing")), List.of()));
        assertThrows(IllegalStateException.class, () -> WorkspaceProjectFamilyService.plan(List.of("one"),
                Map.of("one", project("one", false, "two"), "two", project("two", false, "one")), List.of()));
    }

    private static Project project(String name, boolean open, String... dependencies) {
        return new Project(open, List.of(dependencies), "/workspace/" + name);
    }
}
