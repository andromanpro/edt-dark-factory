// SPDX-License-Identifier: AGPL-3.0-only
package com.codepilot1c.core.agent.worker;

import static org.junit.Assert.*;
import static com.codepilot1c.core.edt.development.WorkerBslValidationTest.observation;

import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import com.codepilot1c.core.tools.ToolResult;
import com.codepilot1c.runtime.agent.AgentMessage;
import com.codepilot1c.runtime.agent.AgentModel;
import com.codepilot1c.runtime.agent.ToolCall;
import com.google.gson.JsonObject;

public class WorkerCorrectionsTest {
    @Test public void resumedRevisionMustPassFinalInspection() {
        var revisions = new JsonObject();
        revisions.addProperty("src/Test.bsl", "a".repeat(64));
        var state = new JsonObject();
        state.add("checked_bsl_revisions", revisions);
        var corrections = new WorkerCorrections();
        corrections.restore(state);
        corrections.beforeCompletion((path, hash) -> {
            assertEquals("src/Test.bsl", path);
            assertEquals("a".repeat(64), hash);
            var check = new JsonObject();
            check.addProperty("path", path);
            check.addProperty("sha256", hash);
            check.addProperty("kind", "source_changed");
            check.addProperty("next_action", "reread");
            check.addProperty("message", "Edited in another task");
            return check;
        });
        assertTrue(corrections.reminder().isPresent());
        var output = new JsonObject();
        corrections.append(output);
        assertFalse(output.get("complete").getAsBoolean());
        assertTrue(output.has("unresolved_writes"));
    }

    @Rule public TemporaryFolder temporary = new TemporaryFolder();
    private static final String ERROR = "Функция 'Округлить' не определена";

    private JsonObject run(boolean correct, AtomicReference<JsonObject> observed) throws Exception {
        var fixture = new EmbeddedWorkerBackendTest.Fixture(temporary);
        AtomicInteger writes = new AtomicInteger();
        fixture.action = args -> {
            var data = new JsonObject();
            data.add("worker_validation", observation("completed", writes.incrementAndGet() == 1 ? ERROR : null, ""));
            return CompletableFuture.completedFuture(ToolResult.success("saved", data));
        };
        var turns = new AtomicInteger();
        AgentModel model = (request, token) -> {
            int turn = turns.incrementAndGet();
            var last = request.messages().get(request.messages().size() - 1);
            if (turn == 2) observed.set(((AgentMessage.Tool)last).result().toJson());
            if (turn == 1 || turn == 3 && correct && last instanceof AgentMessage.Text) {
                return CompletableFuture.completedFuture(AgentMessage.Assistant.tools(List.of(
                        new ToolCall("edit-" + turn, "edit_file", "{\"path\":\"src/Module.bsl\"}"))));
            }
            return CompletableFuture.completedFuture(AgentMessage.Assistant.text("done"));
        };
        var backend = new EmbeddedWorkerBackend((id, spec, task, questions) -> {
            var tools = fixture.tools(spec, questions);
            return new EmbeddedWorkerBackend.Session(model, tools, () -> {}, new JsonObject(), tools::verification);
        });
        var result = backend.start("correction", fixture.spec("correction"), null).result().get(6, TimeUnit.SECONDS);
        assertEquals(correct ? 4 : 3, turns.get());
        assertEquals(correct ? 2 : 1, writes.get());
        return result;
    }

    @Test public void runtimeDeliversTheErrorThenRequestsCorrectionOfPrematureCompletion() throws Exception {
        var observed = new AtomicReference<JsonObject>();
        var result = run(true, observed);
        var feedback = observed.get();
        assertFalse(feedback.get("ok").getAsBoolean());
        assertTrue(feedback.getAsJsonObject("data").get("saved").getAsBoolean());
        var check = feedback.getAsJsonObject("data").getAsJsonObject("validation");
        var first = check.getAsJsonArray("diagnostics").get(0).getAsJsonObject();
        assertEquals("src/Module.bsl", check.get("path").getAsString());
        assertEquals(ERROR, first.get("message").getAsString());
        assertEquals(26, first.get("line").getAsInt());
        assertEquals("COMPLETED", result.get("status").getAsString());
        var evidence = result.getAsJsonObject("verification");
        assertFalse(WorkerCorrections.unresolved(evidence));
        assertEquals(2, evidence.getAsJsonArray("write_history").size());
    }

    @Test public void aSecondTextClaimCannotTurnAnErrorIntoSuccess() throws Exception {
        var result = run(false, new AtomicReference<>());
        assertEquals("FAILED", result.get("status").getAsString());
        assertEquals("UNRESOLVED_WRITE_DIAGNOSTICS", result.get("error_code").getAsString());
        assertTrue(WorkerCorrections.unresolved(result.getAsJsonObject("verification")));
    }

    @Test public void acceptanceRequiresTheCheckedRevisionIncludingNewFiles() {
        var checks = new WorkerCorrections();
        checks.record(ToolResult.success("saved"), observation("completed", null, ""), true);
        var evidence = new JsonObject();
        checks.append(evidence);
        var files = new JsonObject();
        files.addProperty("src/Module.bsl", "a".repeat(64));
        assertTrue(WorkerCorrections.matchesRevisions(evidence, files, new JsonObject()));
        assertTrue(WorkerCorrections.matchesRevisions(evidence, new JsonObject(), files));
        files.addProperty("src/Module.bsl", "b".repeat(64));
        assertFalse(WorkerCorrections.matchesRevisions(evidence, files, new JsonObject()));
        assertFalse(WorkerCorrections.matchesRevisions(evidence, new JsonObject(), new JsonObject()));
    }

    @Test public void sameDefectTwiceStopsBlindEditsAndNeverAuthorizesDelivery() {
        var feedback = new WorkerCorrections();
        var bad = observation("completed", ERROR, "");
        feedback.record(ToolResult.success("ok"), bad, true);
        assertNull(feedback.block(true));
        assertNotNull(feedback.block(false));
        var repeated = feedback.record(ToolResult.success("ok"), bad, true);
        assertEquals("WORKER_NO_PROGRESS", repeated.code());
        assertNotNull(feedback.block(true));
        assertNotNull(feedback.block(false));
    }

    @Test public void failedContextCheckStopsEditsUntilTheSameRevisionCanBeRechecked() {
        var feedback = new WorkerCorrections();
        feedback.record(ToolResult.success("ok"),
                observation("completed", "Переменная 'ЮТест' не определена", "project_context_mismatch"), true);
        assertNotNull(feedback.block(true));
        assertEquals("a".repeat(64), feedback.pendingHash("src/Module.bsl"));
        assertNull(feedback.pendingHash("src/Other.bsl"));
        feedback.record(null, observation("completed", null, ""), false);
        assertNull(feedback.block(false));
    }
}
