// SPDX-License-Identifier: AGPL-3.0-only
package com.codepilot1c.core.tools.file;

import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.function.BiFunction;

import com.codepilot1c.core.diagnostics.BslSilentTypeLinter;
import com.codepilot1c.core.edt.development.TaskBslDiagnostics;
import com.codepilot1c.core.edt.development.WorkerBslValidation;
import com.codepilot1c.core.tools.ToolExecutionContext;
import com.codepilot1c.core.tools.ToolRegistry;
import com.codepilot1c.core.tools.ToolResult;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

/** Returns the saved file observation and rechecks stale markers once. A write is not a validation receipt. */
final class BslPostWriteDiagnostics {

    private BslPostWriteDiagnostics() {
    }

    static CompletableFuture<ToolResult> afterWrite(ToolResult write, ToolExecutionContext context) {
        var change = write.getSourceChange();
        if (context != null && context.initialFileCreation() != null && change != null
                && change.path().startsWith("src/") && BslSilentTypeLinter.isBslPath(change.path())) {
            // The confined worker needs a validation barrier even when there are no markers yet.
            return CompletableFuture.supplyAsync(() -> {
                JsonObject check = WorkerBslValidation.inspect(change.project(), change.path(), change.afterSha256());
                check.addProperty("previous_sha256", change.beforeSha256());
                JsonObject data = write.getStructuredData() == null ? new JsonObject() : write.getStructuredData().deepCopy();
                data.add("worker_validation", check);
                return ToolResult.success(write.getContent(), write.getType(), data).withSourceChange(change);
            });
        }
        if (TaskBslDiagnostics.enabled() && write.isSuccess() && change != null
                && change.path().startsWith("src/") && change.path().toLowerCase(java.util.Locale.ROOT).endsWith(".bsl")) {
            return CompletableFuture.supplyAsync(() -> {
                var check = WorkerBslValidation.inspect(change.project(), change.path(), change.afterSha256());
                var data = write.getStructuredData() == null ? new JsonObject() : write.getStructuredData().deepCopy();
                data.add("post_write_diagnostics", check);
                var message = check.get("message").getAsString();
                if (check.has("bsl_ls")) message += "\n" + TaskBslDiagnostics.summary(check.getAsJsonObject("bsl_ls"));
                return ToolResult.success(write.getContent() + "\n" + message, write.getType(), data).withSourceChange(change);
            });
        }
        return afterWrite(write, (name, args) -> {
            var tool = ToolRegistry.getInstance().getTool(name);
            return tool == null ? completed(ToolResult.failure("Инструмент EDT недоступен: " + name))
                    : tool.execute(args, context);
        });
    }

    static CompletableFuture<ToolResult> afterWrite(ToolResult write,
            BiFunction<String, Map<String, Object>, CompletableFuture<ToolResult>> execute) {
        var change = write.getSourceChange();
        if (!write.isSuccess() || change == null || !change.path().startsWith("src/")
                || !BslSilentTypeLinter.isBslPath(change.path())) {
            return completed(write);
        }

        String project = change.project();
        String path = "/" + project + "/" + change.path();
        Map<String, Object> query = Map.of("scope", "file", "path", path, "project_name", project,
                "max_items", 10, "include_runtime_markers", false);
        return completed(write).thenCompose(ignored -> execute.apply("get_diagnostics", query))
                .handle((snapshot, failure) -> failure == null ? snapshot : null)
                .thenCompose(snapshot -> {
                    if (!isStaleSavedFile(snapshot, path)) {
                        return completed(observed(write, path, snapshot, false));
                    }
                    return rebuildAndRead(write, execute, project, path, query);
                });
    }

    private static CompletableFuture<ToolResult> rebuildAndRead(ToolResult write,
            BiFunction<String, Map<String, Object>, CompletableFuture<ToolResult>> execute,
            String project, String path, Map<String, Object> query) {
        return completed(write).thenCompose(ignored -> execute.apply("edt_clean_project", Map.of(
                "project_name", project))).thenCompose(build -> {
                    if (!build.isSuccess()) {
                        return completed(withDiagnostics(write, path, "build_failed", null,
                                "Инкрементальная сборка после правки не завершилась. Диагностика осталась устаревшей."));
                    }
                    return execute.apply("edt_ready", Map.of("project", project, "timeout_ms", 20000))
                            .thenCompose(ready -> {
                                if (!isModelReady(ready, project)) {
                                    return completed(withDiagnostics(write, path, "model_not_ready", null,
                                            "EDT не подтвердила готовность модели после сборки проекта."));
                                }
                                return execute.apply("get_diagnostics", query)
                                        .thenApply(snapshot -> observed(write, path, snapshot, true));
                            });
                }).exceptionally(failure -> withDiagnostics(write, path, "recheck_failed", null,
                        "Не удалось получить свежую диагностику EDT после правки."));
    }

    private static boolean isModelReady(ToolResult result, String project) {
        if (!result.isSuccess()) {
            return false;
        }
        JsonObject readiness = result.getStructuredData();
        if (readiness == null) {
            // edt_ready publishes its observation as a JSON text result.
            var value = JsonParser.parseString(result.getContent());
            readiness = value.isJsonObject() ? value.getAsJsonObject() : null;
        }
        return hasValue(readiness, "project", project) && hasValue(readiness, "ready", "true");
    }

    private static boolean isStaleSavedFile(ToolResult snapshot, String path) {
        JsonObject state = savedFileState(snapshot, path);
        return hasValue(state, "marker_freshness", "stale");
    }

    private static JsonObject savedFileState(ToolResult snapshot, String path) {
        if (snapshot == null || !snapshot.isSuccess()) {
            return null;
        }
        JsonObject data = snapshot.getStructuredData();
        if (!hasValue(data, "scope", path) || !hasValue(data, "editor_dirty", "false")
                || !data.has("file_status") || !data.get("file_status").isJsonObject()) {
            return null;
        }
        JsonObject state = data.getAsJsonObject("file_status");
        return hasValue(state, "file_state", "synchronized") && hasValue(state, "marker_sources_read", "true")
                ? state : null;
    }

    private static ToolResult observed(ToolResult write, String path, ToolResult snapshot, boolean rebuilt) {
        JsonObject state = savedFileState(snapshot, path);
        if (state == null) {
            return withDiagnostics(write, path, rebuilt ? "recheck_failed" : "unavailable", null,
                    "Модуль записан. Не удалось подтвердить состояние файла и прочитать его диагностику в EDT.");
        }
        if (!hasValue(state, "project_state", "ready")) {
            return withDiagnostics(write, path, "model_not_ready", null,
                    "Готовность проекта не подтверждена. Дождитесь готовности и повторите диагностику файла.");
        }
        boolean noMarkers = hasValue(state, "marker_freshness", "no_markers");
        if (!noMarkers && !hasValue(state, "marker_freshness", "not_older_than_file")) {
            return withDiagnostics(write, path, "freshness_unconfirmed", null,
                    "Свежесть маркеров EDT не подтверждена. Повторите проверку, прежде чем менять код.");
        }
        var errors = snapshot.getStructuredData().get("errors");
        if (errors == null || !errors.isJsonPrimitive() || !errors.getAsJsonPrimitive().isNumber()
                || !errors.getAsString().matches("0|[1-9][0-9]{0,8}") || noMarkers && errors.getAsInt() != 0) {
            return withDiagnostics(write, path, "unavailable", null, "Не удалось проверить число ошибок EDT.");
        }
        return withDiagnostics(write, path, rebuilt ? "rechecked" : "observed", snapshot,
                errors.getAsInt() > 0
                        ? "EDT сообщает об ошибках. Проверьте указанные строки и контекст проекта перед исправлением."
                        : "На момент чтения ошибок нет. Завершение проверки не подтверждено.");
    }

    private static ToolResult withDiagnostics(ToolResult write, String path, String status,
            ToolResult snapshot, String message) {
        JsonObject diagnostics = new JsonObject();
        diagnostics.addProperty("status", status);
        diagnostics.addProperty("path", path);
        diagnostics.addProperty("message", message);
        diagnostics.addProperty("next_action", snapshot == null ? "recheck"
                : snapshot.getStructuredData().get("errors").getAsInt() > 0 ? "inspect_errors" : "verify");
        String text = write.getContent() + "\n\n" + message;
        if (snapshot != null) {
            diagnostics.add("snapshot", snapshot.getStructuredData().deepCopy());
            text += "\n\n" + snapshot.getContent();
        }
        JsonObject data = write.getStructuredData() == null ? new JsonObject() : write.getStructuredData().deepCopy();
        data.add("post_write_diagnostics", diagnostics);
        return ToolResult.success(text, write.getType(), data).withSourceChange(write.getSourceChange());
    }

    private static boolean hasValue(JsonObject object, String member, String value) {
        return object != null && object.has(member) && object.get(member).isJsonPrimitive()
                && value.equals(object.get(member).getAsString());
    }

    private static CompletableFuture<ToolResult> completed(ToolResult result) {
        return CompletableFuture.completedFuture(result);
    }
}
