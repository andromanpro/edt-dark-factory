// SPDX-License-Identifier: AGPL-3.0-only
package com.codepilot1c.core.tools.file;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;

import org.junit.Test;

import com.codepilot1c.core.session.AgentSourceChange;
import com.codepilot1c.core.tools.ToolResult;
import com.google.gson.JsonObject;

public class BslPostWriteDiagnosticsTest {
    private static final String PROJECT = "SalesExtension";
    private static final String MODULE = "src/Catalogs/Product/ObjectModule.bsl";
    private static final String PATH = "/" + PROJECT + "/" + MODULE;

    @Test
    public void staleMarkersRebuildOnlyTheEditedProjectAndReturnNewDiagnostics() {
        var write = writeReceipt(MODULE);
        var probe = new Probe(snapshot(PATH, "stale", false, 8), ToolResult.success("built"),
                ready(true), snapshot(PATH, "not_older_than_file", false, 1));

        var result = probe.run(write);
        assertEquals(List.of("get_diagnostics", "edt_clean_project", "edt_ready", "get_diagnostics"), probe.calls);
        assertEquals(Map.of("project_name", PROJECT), probe.arguments.get(1));
        assertEquals(PROJECT, probe.arguments.get(2).get("project"));
        assertEquals(PATH, probe.arguments.get(0).get("path"));
        assertEquals(probe.arguments.get(0), probe.arguments.get(3));
        assertEquals("rechecked", status(result));
        assertEquals(1, diagnostics(result).getAsJsonObject("snapshot").get("errors").getAsInt());
        assertTrue(result.getContent().contains("errors: 1"));
        assertFalse(result.getContent().contains("errors: 8"));
        assertEquals("saved", result.getStructuredString("write_status"));
        assertSame(write.getSourceChange(), result.getSourceChange());
    }

    @Test
    public void currentErrorsAreVisibleAfterAnOrdinaryWrite() {
        var write = writeReceipt(MODULE);
        var probe = new Probe(snapshot(PATH, "not_older_than_file", false, 1));
        var result = probe.run(write);
        assertEquals(List.of("get_diagnostics"), probe.calls);
        assertTrue(result.isSuccess());
        assertSame(write.getSourceChange(), result.getSourceChange());
        assertTrue(result.getContentForLlm().contains("Module saved"));
        assertTrue(result.getContentForLlm().contains("26: Функция 'Округлить' не определена"));
        assertEquals("observed", status(result));
        assertEquals("inspect_errors", diagnostics(result).get("next_action").getAsString());
        assertEquals("saved", result.getStructuredString("write_status"));
    }

    @Test
    public void emptyObservationIsNotAnAcceptanceReceipt() {
        var result = new Probe(snapshot(PATH, "no_markers", false, 0)).run(writeReceipt(MODULE));
        assertEquals("observed", status(result));
        assertEquals("verify", diagnostics(result).get("next_action").getAsString());
        assertTrue(result.getContentForLlm().contains("не подтверждено"));
    }

    @Test
    public void dirtyForeignAndUnavailableResultsCannotMasqueradeAsCleanOrLeakMarkers() {
        var write = writeReceipt(MODULE);
        for (var snapshot : List.of(snapshot(PATH, "stale", true, 8), snapshot("/Other/" + MODULE, "stale", false, 8),
                ToolResult.failure("diagnostics unavailable"), ToolResult.success("no evidence"))) {
            var probe = new Probe(snapshot);
            var result = probe.run(write);
            assertTrue(result.isSuccess());
            assertEquals("unavailable", status(result));
            assertFalse(diagnostics(result).has("snapshot"));
            assertFalse(result.getContentForLlm().contains("errors: 8"));
            assertEquals(List.of("get_diagnostics"), probe.calls);
        }
    }

    @Test
    public void busyProjectAndUnknownTimestampsRequireAnotherCheck() {
        var building = snapshot(PATH, "not_older_than_file", false, 1);
        building.getStructuredObject("file_status").addProperty("project_state", "building");
        for (var probe : List.of(new Probe(building), new Probe(snapshot(PATH, "unknown", false, 2)))) {
            var result = probe.run(writeReceipt(MODULE));
            assertEquals("recheck", diagnostics(result).get("next_action").getAsString());
            assertFalse(result.getContentForLlm().contains("Округлить"));
            assertEquals(List.of("get_diagnostics"), probe.calls);
        }
    }

    @Test
    public void failedCollectorPreservesTheSaveAndReportsTheUnavailableCheck() {
        var write = writeReceipt(MODULE);
        var result = BslPostWriteDiagnostics.afterWrite(write,
                (name, args) -> CompletableFuture.failedFuture(new IllegalStateException("private note"))).join();
        assertSame(write.getSourceChange(), result.getSourceChange());
        assertEquals("unavailable", status(result));
        assertFalse(result.getContentForLlm().contains("private note"));
    }

    @Test
    public void failedWritesAndOtherFileTypesDoNotRequestDiagnostics() {
        var probe = new Probe();
        var write = writeReceipt("docs/Notes.md");
        assertSame(write, probe.run(write));
        var failure = ToolResult.failure("cannot save");
        assertSame(failure, probe.run(failure));
        var unchanged = ToolResult.success("unchanged");
        assertSame(unchanged, probe.run(unchanged));
        assertTrue(probe.calls.isEmpty());
    }

    @Test
    public void rebuildFailureKeepsTheSuccessfulWriteAndReportsTheFailedCheck() {
        var write = writeReceipt(MODULE);
        var probe = new Probe(snapshot(PATH, "stale", false, 8), ToolResult.failure("build failed"));
        var result = probe.run(write);
        assertTrue(result.isSuccess());
        assertEquals(List.of("get_diagnostics", "edt_clean_project"), probe.calls);
        assertEquals("build_failed", status(result));
        assertFalse(diagnostics(result).has("snapshot"));
    }

    @Test
    public void unreadyModelDoesNotReturnTheOldMarkersAsANewCheck() {
        var probe = new Probe(snapshot(PATH, "stale", false, 8), ToolResult.success("built"), ready(false));
        var result = probe.run(writeReceipt(MODULE));
        assertEquals(List.of("get_diagnostics", "edt_clean_project", "edt_ready"), probe.calls);
        assertEquals("model_not_ready", status(result));
        assertFalse(diagnostics(result).has("snapshot"));
    }

    @Test
    public void staleMarkersAfterBuildAreExplicitlyUnconfirmedAndDoNotLoop() {
        var probe = new Probe(snapshot(PATH, "stale", false, 8), ToolResult.success("built"),
                ready(true), snapshot(PATH, "stale", false, 8));
        var result = probe.run(writeReceipt(MODULE));
        assertEquals("freshness_unconfirmed", status(result));
        assertEquals(4, probe.calls.size());
    }

    private static ToolResult writeReceipt(String module) {
        var data = new JsonObject();
        data.addProperty("write_status", "saved");
        return ToolResult.success("Module saved", data).withSourceChange(
                AgentSourceChange.of(PROJECT, "file:/test/" + PROJECT, module, "before", "after"));
    }

    private static ToolResult snapshot(String path, String freshness, boolean dirty, int errors) {
        var state = new JsonObject();
        state.addProperty("project_state", "ready");
        state.addProperty("file_state", "synchronized");
        state.addProperty("marker_sources_read", true);
        state.addProperty("marker_freshness", freshness);
        var data = new JsonObject();
        data.addProperty("scope", path);
        data.addProperty("editor_dirty", dirty);
        data.addProperty("errors", errors);
        data.add("file_status", state);
        return ToolResult.success("errors: " + errors + (errors > 0
                ? "\n26: Функция 'Округлить' не определена" : ""), data);
    }

    private static ToolResult ready(boolean ready) {
        var data = new JsonObject();
        data.addProperty("project", PROJECT);
        data.addProperty("ready", ready);
        return ToolResult.success(data.toString());
    }

    private static JsonObject diagnostics(ToolResult result) {
        return result.getStructuredData().getAsJsonObject("post_write_diagnostics");
    }

    private static String status(ToolResult result) {
        return diagnostics(result).get("status").getAsString();
    }

    private static final class Probe {
        private final ArrayDeque<ToolResult> replies;
        private final List<String> calls = new ArrayList<>();
        private final List<Map<String, Object>> arguments = new ArrayList<>();

        private Probe(ToolResult... replies) {
            this.replies = new ArrayDeque<>(List.of(replies));
        }

        private ToolResult run(ToolResult write) {
            return BslPostWriteDiagnostics.afterWrite(write, (name, args) -> {
                calls.add(name);
                arguments.add(args);
                assertFalse("Unexpected EDT call: " + name, replies.isEmpty());
                return CompletableFuture.completedFuture(replies.remove());
            }).join();
        }
    }
}
