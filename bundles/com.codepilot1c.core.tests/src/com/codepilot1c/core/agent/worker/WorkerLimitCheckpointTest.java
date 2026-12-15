// SPDX-License-Identifier: AGPL-3.0-only
package com.codepilot1c.core.agent.worker;

import static org.junit.Assert.*;
import java.nio.file.Files;
import java.nio.file.Path;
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

public class WorkerLimitCheckpointTest {
    @Rule public TemporaryFolder temp = new TemporaryFolder();

    private final class Stand {
        final EmbeddedWorkerBackendTest.Fixture fixture;
        final Path store;
        final JsonObject spec;
        final AtomicInteger calls = new AtomicInteger();
        final AtomicReference<String> resumedPrompt = new AtomicReference<>();
        boolean loop;

        Stand() throws Exception {
            fixture = new EmbeddedWorkerBackendTest.Fixture(temp);
            store = temp.newFolder().toPath();
            spec = fixture.spec("limit");
            spec.addProperty("max_steps", 1);
            fixture.action = ignored -> {
                try { Files.writeString(fixture.module,"saved once"); }
                catch (Exception e) { return CompletableFuture.failedFuture(e); }
                return CompletableFuture.completedFuture(ToolResult.success("saved"));
            };
        }
        WorkerService open() throws Exception {
            AgentModel model = (request, token) -> {
                int n = calls.incrementAndGet();
                if (n > 1) resumedPrompt.set(request.messages().toString());
                return CompletableFuture.completedFuture(n == 1 || loop
                        ? AgentMessage.Assistant.tools(List.of(new ToolCall("edit"+n, "edit_file",
                                "{\"path\":\"src/Module.bsl\"}")))
                        : AgentMessage.Assistant.text("done"));
            };
            return new WorkerService(store, fixture.root, fixture.backend(model,new AtomicInteger()));
        }
    }

    private static JsonObject end(WorkerService service, String id) throws Exception {
        long until = System.nanoTime()+TimeUnit.SECONDS.toNanos(8);
        while (System.nanoTime() < until) {
            var state = service.status(id, true);
            if (state.has("result")) return state;
            Thread.sleep(5);
        }
        throw new AssertionError(service.status(id, true));
    }

    @Test public void resumeAfterRestartContinuesSavedSourceExactlyOnce() throws Exception {
        var stand = new Stand();
        String id;
        String key;
        try (var service = stand.open()) {
            id = service.submit(stand.spec).get("job_id").getAsString();
            var paused = end(service, id);
            assertEquals("paused_limit",paused.get("task_state").getAsString());
            assertEquals("step_limit",paused.getAsJsonObject("limit_pause").get("reason").getAsString());
            assertFalse(paused.has("resume_snapshot"));
            assertFalse(paused.get("worker_requires_verification").getAsBoolean());
            assertEquals("saved once",Files.readString(stand.fixture.module));
            key = paused.getAsJsonObject("limit_pause").get("pause_id").getAsString();
        }
        try (var service = stand.open()) {
            assertThrows(IllegalArgumentException.class, () -> service.resume(id, "wrong"));
            service.resume(id, key);
            service.resume(id, key);
            var done = end(service, id);
            assertEquals("COMPLETED", done.get("status").getAsString());
            assertEquals(id, done.get("job_id").getAsString());
            assertEquals(1, done.getAsJsonArray("limit_history").size());
            assertEquals(1, stand.fixture.dispatches.get());
            assertEquals(2,done.getAsJsonObject("task_totals").get("model_requests").getAsInt());
            assertTrue(done.getAsJsonObject("task_totals").get("cost").isJsonNull());
            assertTrue(stand.resumedPrompt.get().contains("Resume this same task"));
            assertEquals("COMPLETED", service.resume(id, key).get("status").getAsString());
            assertEquals(2,stand.calls.get());
        }
    }

    @Test public void explicitAutomaticBudgetContinuesAfterSettledStep() throws Exception {
        var stand = new Stand();
        stand.spec.addProperty("auto_continuations", 1);
        try (var service = stand.open()) {
            var id = service.submit(stand.spec).get("job_id").getAsString();
            var done = end(service,id);
            assertEquals("COMPLETED", done.get("status").getAsString());
            assertTrue(done.getAsJsonArray("limit_history").get(0).getAsJsonObject().get("automatic").getAsBoolean());
            assertEquals(2, stand.calls.get());
        }
    }

    @Test public void unchangedFilesStopAutoLoopAndAllowCancellation() throws Exception {
        var stand = new Stand();
        stand.loop = true;
        stand.spec.addProperty("auto_continuations", 3);
        try (var service = stand.open()) {
            String id = service.submit(stand.spec).get("job_id").getAsString();
            var paused = end(service, id);
            assertEquals(2, stand.calls.get());
            assertTrue(paused.getAsJsonObject("limit_pause").get("no_progress").getAsBoolean());
            String key = paused.getAsJsonObject("limit_pause").get("pause_id").getAsString();
            assertEquals("CANCELLED",service.cancel(id).get("status").getAsString());
            assertThrows(IllegalStateException.class, () -> service.resume(id,key));
        }
    }

    @Test public void otherChangesCannotBeSilentlyResumedOrOverwritten() throws Exception {
        var stand = new Stand();
        try (var service = stand.open()) {
            String id = service.submit(stand.spec).get("job_id").getAsString();
            String key = end(service,id).getAsJsonObject("limit_pause").get("pause_id").getAsString();
            Files.writeString(stand.fixture.module, "human change");
            assertThrows(IllegalStateException.class, () -> service.resume(id,key));
            assertEquals("human change",Files.readString(stand.fixture.module));
            assertEquals(1,stand.calls.get());
        }
    }

    @Test public void submissionCannotInjectEvidenceOrAnUnlimitedBudget() throws Exception {
        var stand = new Stand();
        try (var service = stand.open()) {
            stand.spec.addProperty("auto_continuations",4);
            assertThrows(IllegalArgumentException.class, () -> service.submit(stand.spec));
            stand.spec.remove("auto_continuations");
            stand.spec.add(WorkerLimitCheckpoint.HOST_STATE,new JsonObject());
            assertThrows(IllegalArgumentException.class, () -> service.submit(stand.spec));
            assertEquals(0,stand.calls.get());
        }
    }

    @Test public void timedOutTaskResumesOnlyAfterExplicitStateReview() throws Exception {
        var stand = new Stand();
        var attempts = new AtomicInteger();
        try (var service = new WorkerService(stand.store,stand.fixture.root,(id,spec,cb) -> new WorkerBackend.Run(){
            final CompletableFuture<JsonObject> stopped = CompletableFuture.completedFuture(done());
            JsonObject done() {
                JsonObject result = new JsonObject();
                result.addProperty("status", attempts.incrementAndGet() == 1 ? "TIMED_OUT" : "COMPLETED");
                return result;
            }
            public void cancel() {}
            public CompletableFuture<JsonObject> result() { return stopped; }
        })) {
            String id = service.submit(stand.spec).get("job_id").getAsString();
            String key = end(service,id).getAsJsonObject("limit_pause").get("pause_id").getAsString();
            JsonObject audit = new JsonObject();
            audit.addProperty("state_verified", true);
            audit.addProperty("verdict", "changes_required");
            audit.addProperty("elapsed_ms", 0);
            audit.addProperty("artifact_sha256", "a".repeat(64));
            service.recordAudit(id, audit);
            service.resume(id, key);
            assertEquals("COMPLETED",end(service, id).get("status").getAsString());
            assertEquals(2,attempts.get());
        }
    }

    @Test public void expiryRequiresReviewBeforeResume() throws Exception {
        var stand = new Stand();
        try (var service = new WorkerService(stand.store,stand.fixture.root,(id,spec,cb) -> new WorkerBackend.Run(){
            public void cancel() {}
            public CompletableFuture<JsonObject> result() {
                JsonObject result = new JsonObject();
                result.addProperty("status","TIMED_OUT");
                return CompletableFuture.completedFuture(result);
            }
        })) {
            String id=service.submit(stand.spec).get("job_id").getAsString();
            var paused=end(service,id);
            assertEquals("verify_before_resume",paused.getAsJsonObject("progress").get("phase").getAsString());
            String key=paused.getAsJsonObject("limit_pause").get("pause_id").getAsString();
            assertThrows(IllegalStateException.class, () -> service.resume(id,key));
        }
    }
}
