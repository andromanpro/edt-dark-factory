// SPDX-License-Identifier: AGPL-3.0-only
package com.codepilot1c.core.edt.development;

import static org.junit.Assert.*;
import java.util.List;
import java.util.stream.IntStream;

import org.junit.Test;

import com.codepilot1c.core.edt.development.EdtChangeSetService.BslError;
import com.codepilot1c.core.edt.development.EdtChangeSetService.CheckedErrors;
import com.codepilot1c.core.session.AgentSourceChange;
import com.google.gson.JsonObject;

public class WorkerBslValidationTest {
    private static final String PATH = "src/Module.bsl";

    @Test public void taskDiagnosticsRequireAnExactSuccessfulReport() {
        var edi = observation("completed", null, "");
        var report = new JsonObject();
        report.addProperty("status", "unconfirmed");
        assertEquals("validation_unavailable", TaskBslDiagnostics.combine(edi, report).get("kind").getAsString());
        report.addProperty("status", "completed");
        report.addProperty("sha256", "b".repeat(64));
        report.addProperty("errors", 0);
        report.add("diagnostics", new com.google.gson.JsonArray());
        assertEquals("source_changed", TaskBslDiagnostics.combine(edi, report).get("kind").getAsString());
        report.addProperty("sha256", "a".repeat(64));
        assertEquals("validated", TaskBslDiagnostics.combine(edi, report).get("kind").getAsString());
        report.addProperty("errors", 2);
        assertEquals("source_diagnostics", TaskBslDiagnostics.combine(edi, report).get("kind").getAsString());
        assertEquals("validated", edi.get("kind").getAsString());
    }

    public static JsonObject observation(String status, String error, String context) {
        var errors = error == null ? List.<BslError>of() : List.of(new BslError(26, "bsl.check", "edt", error));
        return WorkerBslValidation.describe(PATH, "a".repeat(64), new CheckedErrors(status, 1, errors), () -> context);
    }

    @Test public void rejectedTextIsReturnedOnlyForRolledBackWritesAndNotPersisted() {
        var receipt = new java.util.LinkedHashMap<String,Object>();
        receipt.put("phase", "rolled_back");
        receipt.put("previous_sha256", "previous-hash");
        receipt.put("candidate_sha256", "candidate-hash");
        receipt.put("new_errors", List.of(new BslError(26, "bsl", "", "Unknown function")));
        String rejected = "\n".repeat(25) + "Итог = Округлить(Сумма);";
        var feedback = EdtChangeSetService.writeFeedback(PATH,
                rejected.getBytes(java.nio.charset.StandardCharsets.UTF_8), receipt, "previous-hash");
        assertEquals(rejected, feedback.get("rejected_content"));
        assertEquals("previous", feedback.get("observed_revision"));
        assertEquals("correct_candidate", feedback.get("next_action"));
        assertFalse(receipt.containsKey("rejected_content"));
        var large = EdtChangeSetService.writeFeedback(PATH,
                (rejected + "\n" + "x".repeat(9000)).getBytes(java.nio.charset.StandardCharsets.UTF_8), receipt, "third");
        assertEquals("reread", large.get("next_action"));
        assertFalse(large.containsKey("rejected_content"));
        assertEquals(java.util.Map.of(26, "Итог = Округлить(Сумма);"), large.get("rejected_lines"));
        receipt.put("phase", "accepted");
        assertFalse(EdtChangeSetService.writeFeedback(PATH, new byte[0], receipt, "candidate-hash")
                .containsKey("rejected_content"));
    }

    @Test public void revisionCoversTheUnabridgedSource() {
        var before = "a".repeat(12000);
        var one = AgentSourceChange.of("P", "file:/P", PATH, before, "b".repeat(12000));
        var two = AgentSourceChange.of("P", "file:/P", PATH, before, "b".repeat(12000) + "c");
        assertTrue(one.excerpt());
        assertEquals(one.after(), two.after());
        assertNotEquals(one.afterSha256(), two.afterSha256());
        assertEquals(one.beforeSha256(), two.beforeSha256());
    }

    @Test public void timeoutsAndChangedSourcesAreNeverCodeDefects() {
        for (String status : List.of("timed_out", "unavailable", "stale_source", "source_changed")) {
            var result = observation(status, "obsolete", "");
            assertFalse(result.has("diagnostics"));
            assertFalse(result.toString().contains("obsolete"));
            assertEquals(status.contains("source") ? "reread" : "recheck", result.get("next_action").getAsString());
        }
    }

    @Test public void noFalsePositiveForOrdinaryUnknownMethod() {
        var result = observation("completed", "Функция 'Округлить' не определена", "project_context_mismatch");
        assertEquals("inspect_errors", result.get("next_action").getAsString());
        assertFalse(result.has("context_status"));
        assertEquals(26, result.getAsJsonArray("diagnostics").get(0).getAsJsonObject().get("line").getAsInt());
        assertEquals("validated", observation("completed", null, "").get("kind").getAsString());
    }

    @Test public void missingTestSymbolsTriggerContextCheckEvenAfterFirstTenRows() {
        var errors = IntStream.range(0, 12).mapToObj(i -> new BslError(i, "bsl.check", "",
                i == 11 ? "Переменная 'ЮТТесты' не определена [Сервер]" : "error")).toList();
        var result = WorkerBslValidation.describe(PATH, "a".repeat(64), new CheckedErrors("completed", 42, errors),
                () -> "project_context_mismatch");
        assertTrue(result.get("truncated").getAsBoolean());
        assertEquals(10, result.getAsJsonArray("diagnostics").size());
        assertEquals(12, result.get("errors").getAsInt());
        assertEquals("environment", result.get("kind").getAsString());
        assertEquals("ask_architect", result.get("next_action").getAsString());
    }

    @Test public void anUnavailableContextPluginGivesAnActionableReasonWithoutRevealingNativeDetails() {
        var errors = List.of(new BslError(9, "bsl.check", "edt", "Переменная 'ЮТест' не определена [Сервер]"));
        var result = WorkerBslValidation.describe(PATH, "a".repeat(64), new CheckedErrors("completed", 2, errors),
                () -> { throw new com.codepilot1c.core.workspace.EdtProjectContextService.ContextException(
                        "CONTEXT_PLUGIN_UNAVAILABLE", "private native exception"); });
        assertEquals("environment", result.get("kind").getAsString());
        assertEquals("CONTEXT_PLUGIN_UNAVAILABLE", result.get("context_error").getAsString());
        assertEquals("ask_architect", result.get("next_action").getAsString());
        assertTrue(result.get("message").getAsString().contains("EDT Extension Tweaks"));
        assertFalse(result.toString().contains("private native exception"));
    }

    @Test public void anUnknownTestEngineIsAnUnconfirmedDependencyUntilLinksAreVerified() {
        for (String status : List.of("no_effective_context", "linked", "unknown")) {
            var result = observation("completed", "Переменная 'ЮТест' не определена", status);
            assertEquals("dependency_unconfirmed", result.get("kind").getAsString());
            assertEquals(status, result.get("context_status").getAsString());
            assertEquals("ask_architect", result.get("next_action").getAsString());
        }
    }
}
