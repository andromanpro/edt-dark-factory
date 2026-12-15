// SPDX-License-Identifier: AGPL-3.0-only
package com.codepilot1c.core.agent.worker;

import java.util.List;
import java.util.Set;
import java.util.UUID;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;

/** Durable technical pauses. Authority, project, model and limits stay in the original specification. */
final class WorkerLimitCheckpoint {
    static final String HOST_STATE = "host_resume_state";
    private static final String PAUSE = "limit_pause";
    private static final String HISTORY = "limit_history";
    private static final String SAVED = "resume_snapshot";
    private WorkerLimitCheckpoint() {}

    static int automaticRuns(JsonObject spec) {
        if (!spec.has("auto_continuations")) return 0;
        var item = spec.get("auto_continuations");
        if (!item.isJsonPrimitive() || !item.getAsJsonPrimitive().isNumber()
                || !item.getAsString().matches("[0-3]")) {
            throw new IllegalArgumentException("auto_continuations must be an integer from 0 to 3");
        }
        return item.getAsInt();
    }

    static boolean paused(JsonObject document) {
        return document.has(PAUSE) && !document.has("cancel_requested")
                && Set.of("FAILED", "TIMED_OUT").contains(document.get("status").getAsString());
    }

    static boolean replayed(JsonObject document, String key) {
        if (document.has(HISTORY)) for (var entry : document.getAsJsonArray(HISTORY)) {
            if (entry.getAsJsonObject().get("pause_id").getAsString().equals(key)) return true;
        }
        return false;
    }

    static boolean capture(JsonObject document) {
        String status = document.get("status").getAsString();
        JsonObject result = document.getAsJsonObject("result");
        boolean timed = "TIMED_OUT".equals(status);
        if (!timed && !("FAILED".equals(status) && result.has("error_code")
                && "STEP_LIMIT".equals(result.get("error_code").getAsString()))) return false;
        if (document.has("cancel_requested") || document.has("persistence_failed")
                || !"complete".equals(document.get("input_snapshot_status").getAsString())
                || !document.has("started_at") || document.has("question")) return false;
        JsonObject spec = document.getAsJsonObject("specification");
        JsonObject verification = result.getAsJsonObject("verification");
        var saved = new JsonObject();
        saved.add("specification_sha256", document.get("specification_sha256"));
        for (String field : List.of("inputs_after", "new_outputs_after", "context_after", "environment")) {
            if (document.has(field)) saved.add(field, document.get(field).deepCopy());
        }
        if (verification != null) saved.add("verification", verification.deepCopy());
        String revision = WorkerService.specificationSha256(saved);
        JsonObject pause = new JsonObject();
        pause.addProperty("pause_id", UUID.randomUUID().toString());
        pause.addProperty("reason", timed ? "time_limit" : "step_limit");
        pause.addProperty("snapshot_sha256", revision);
        pause.addProperty("next_steps", spec.get("max_steps").getAsInt());
        pause.addProperty("next_timeout_ms", spec.get("timeout_ms").getAsLong());
        pause.addProperty("next_action", nextAction(verification));
        pause.addProperty("no_progress", document.has(SAVED) && revision.equals(
                WorkerService.specificationSha256(document.getAsJsonObject(SAVED))));
        document.add(PAUSE, pause);
        document.add(SAVED, saved);
        return true;
    }

    private static String nextAction(JsonObject evidence) {
        if (WorkerCorrections.unresolved(evidence)) {
            return evidence.getAsJsonArray("unresolved_writes").get(0).getAsJsonObject().get("next_action").getAsString();
        }
        if (evidence != null && evidence.has("delivery_receipt")) return "verify_delivery_and_continue_checks";
        return "review_saved_progress";
    }

    static boolean safeBoundary(JsonObject document) {
        if (!paused(document) || !"FAILED".equals(document.get("status").getAsString())) return false;
        JsonObject verification = document.getAsJsonObject(SAVED).getAsJsonObject("verification");
        if (verification != null && (verification.has("native_failure") || verification.has("delivery_attempt")
                || verification.has("tool_operations_pending")
                || verification.has("requires_state_verification") && verification.get("requires_state_verification").getAsBoolean())) {
            return false;
        }
        JsonObject metrics = document.getAsJsonObject("metrics");
        // A timeout or an unconfirmed controller settlement must be audited by the owner.
        return metrics != null && metrics.has("frozen") && metrics.get("frozen").getAsBoolean()
                && metrics.has("durations_complete") && metrics.get("durations_complete").getAsBoolean()
                && metrics.has("tool_calls") && metrics.get("tool_calls").equals(metrics.get("tool_settled_calls"))
                && metrics.has("model_requests") && metrics.get("model_requests").equals(metrics.get("model_settled_calls"));
    }

    static boolean automatic(JsonObject doc) {
        if (!safeBoundary(doc)) return false;
        var pause = doc.getAsJsonObject(PAUSE);
        int prior = doc.has(HISTORY) ? doc.getAsJsonArray(HISTORY).size() : 0;
        return prior < automaticRuns(doc.getAsJsonObject("specification"))
                && !pause.get("no_progress").getAsBoolean()
                && !Set.of("ask_architect", "reread").contains(pause.get("next_action").getAsString());
    }

    static JsonObject checkedSnapshot(JsonObject doc) {
        JsonObject snapshot = doc.getAsJsonObject(SAVED);
        if (snapshot == null || !snapshot.get("specification_sha256").equals(doc.get("specification_sha256"))
                || !WorkerService.specificationSha256(snapshot).equals(doc.getAsJsonObject(PAUSE).get("snapshot_sha256").getAsString())) {
            throw new IllegalStateException("The saved worker checkpoint no longer matches this assignment");
        }
        return snapshot;
    }

    static JsonObject requeue(JsonObject original, String key, boolean automatic) {
        if (!paused(original) || !key.equals(original.getAsJsonObject(PAUSE).get("pause_id").getAsString())) {
            throw new IllegalArgumentException("No matching technical pause for this job");
        }
        var doc = original.deepCopy();
        var pause = doc.remove(PAUSE).getAsJsonObject();
        pause.addProperty("automatic", automatic);
        for (String name : List.of("metrics", "started_at", "completed_at", "execution_wall_ms",
                "queue_ms", "audits", "backend_settled_at", "timeout_exceeded")) {
            if (doc.has(name)) pause.add(name, doc.remove(name));
        }
        JsonArray history = doc.has(HISTORY) ? doc.getAsJsonArray(HISTORY) : new JsonArray();
        history.add(pause);
        doc.add(HISTORY, history);
        for (String name : List.of("result", "backend_settlement", "input_snapshot_status",
                "inputs_after", "new_outputs_after", "context_after", "requires_state_verification")) doc.remove(name);
        doc.addProperty("status", "QUEUED");
        doc.addProperty("submitted_at", java.time.Instant.now().toString());
        return doc;
    }

    static JsonObject prompt(JsonObject saved) {
        var summary = new JsonObject();
        for (String field : List.of("checked_bsl_revisions", "unresolved_writes", "complete")) {
            if (saved.has(field)) summary.add(field, saved.get(field).deepCopy());
        }
        if (saved.has("delivery_receipt")) summary.add("delivery_id",
                saved.getAsJsonObject("delivery_receipt").get("delivery_id"));
        var tests = new JsonArray();
        if (saved.has("receipts")) for (var entry : saved.getAsJsonArray("receipts")) {
            tests.addAll(entry.getAsJsonObject().getAsJsonArray("tests"));
        }
        summary.add("verified_tests", tests);
        var ui = new JsonArray();
        if (saved.has("ui_execution")) for (var entry : saved.getAsJsonObject("ui_execution").getAsJsonArray("receipts")) {
            ui.add(entry.getAsJsonObject().get("case_name"));
        }
        summary.add("verified_ui_cases", ui);
        return summary;
    }

    static JsonObject saved(JsonObject doc) {
        if (!doc.has(SAVED)) return null;
        if (doc.has(PAUSE)) return checkedSnapshot(doc);
        var history = doc.getAsJsonArray(HISTORY);
        if (history == null || history.isEmpty()) throw new IllegalStateException("Missing worker pause history");
        var checkpoint = doc.getAsJsonObject(SAVED);
        var last = history.get(history.size() - 1).getAsJsonObject();
        if (!WorkerService.specificationSha256(checkpoint).equals(last.get("snapshot_sha256").getAsString())
                || !doc.get("specification_sha256").equals(checkpoint.get("specification_sha256"))) {
            throw new IllegalStateException("Worker continuation no longer matches its checkpoint");
        }
        return checkpoint;
    }

    private static JsonObject totals(JsonObject view) {
        var segments = new java.util.ArrayList<JsonObject>();
        if (view.has(HISTORY)) view.getAsJsonArray(HISTORY).forEach(item -> segments.add(item.getAsJsonObject()));
        segments.add(view);
        long calls = 0, tokens = 0, elapsed = 0;
        var cost = java.math.BigDecimal.ZERO;
        boolean completeCost = true, completeTokens = true;
        for (JsonObject item : segments) {
            if (item.has("execution_wall_ms")) elapsed += item.get("execution_wall_ms").getAsLong();
            var metrics = item.getAsJsonObject("metrics");
            if (metrics == null || !metrics.has("model_requests")) {
                completeTokens = completeCost = false;
                continue;
            }
            int requests = metrics.get("model_requests").getAsInt();
            calls += requests;
            if (requests == 0) continue;
            if (metrics.has("usage") && metrics.get("usage").isJsonObject()
                    && metrics.getAsJsonObject("usage").has("total_tokens")) {
                tokens += metrics.getAsJsonObject("usage").get("total_tokens").getAsLong();
            } else completeTokens = false;
            if (metrics.has("cost") && metrics.get("cost").isJsonPrimitive()
                    && metrics.getAsJsonPrimitive("cost").isNumber()) cost = cost.add(metrics.get("cost").getAsBigDecimal());
            else completeCost = false;
            completeTokens &= metrics.has("usage_reported_requests") && requests == metrics.get("usage_reported_requests").getAsInt();
            completeCost &= metrics.has("cost_reported_requests") && requests == metrics.get("cost_reported_requests").getAsInt();
        }
        var totals = new JsonObject();
        totals.addProperty("segments", segments.size());
        totals.addProperty("model_requests", calls);
        totals.addProperty("completed_wall_ms", elapsed);
        totals.addProperty("tokens", completeTokens ? Long.valueOf(tokens) : null);
        totals.addProperty("cost", completeCost ? cost : null);
        return totals;
    }

    static void annotate(JsonObject view) {
        view.remove(SAVED);
        if (view.has(PAUSE) || view.has(HISTORY)) view.add("task_totals", totals(view));
        if (!paused(view) || "rejected".equals(view.get("acceptance_status").getAsString())) return;
        var pause = view.getAsJsonObject(PAUSE);
        boolean review = view.has("requires_state_verification") && view.get("requires_state_verification").getAsBoolean();
        view.addProperty("acceptance_status", "paused_limit");
        view.addProperty("task_state", "paused_limit");
        view.getAsJsonObject("progress").addProperty("phase", review ? "verify_before_resume" : "paused_limit");
        pause.addProperty("requires_state_verification", review);
    }
}
