// SPDX-License-Identifier: AGPL-3.0-only
package com.codepilot1c.core.edt.development;

import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

import org.eclipse.core.resources.IProject;
import org.eclipse.core.resources.ResourcesPlugin;

import com.codepilot1c.core.workspace.EdtProjectContextService;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;

/** Validates the exact saved revision. No edit, rollback, project rebuild or change of project links. */
public final class WorkerBslValidation {
    private static final Pattern YAX_SYMBOL = Pattern.compile(
            "(?iu)(?<![\\p{L}\\p{N}_])(ЮТест|ЮТТесты|YAxUnit)(?![\\p{L}\\p{N}_])");
    private WorkerBslValidation() {}

    public static JsonObject inspect(String projectName, String path, String sha256) {
        try {
            IProject project = ResourcesPlugin.getWorkspace().getRoot().getProject(projectName);
            var file = project.getFile(path);
            var check = EdtChangeSetService.checkedErrors(project, file, path, sha256, 20000);
            var observation = describe(path, sha256, check, () -> {
                var links = new EdtProjectContextService().execute(projectName, "inspect", null, true, false).after();
                if (!links.cacheMatchesPersistent()) return "project_context_mismatch";
                return links.effectiveContexts().isEmpty() ? "no_effective_context" : "linked";
            });
            if (!TaskBslDiagnostics.enabled() || !"completed".equals(check.status())
                    || !path.toLowerCase(Locale.ROOT).endsWith(".bsl")) return observation;
            var ls = TaskBslDiagnostics.inspect(file.getFullPath().toPortableString(), sha256);
            return TaskBslDiagnostics.combine(observation, ls);
        } catch (Exception | LinkageError failure) {
            if (failure instanceof InterruptedException) Thread.currentThread().interrupt();
            return describe(path, sha256, new EdtChangeSetService.CheckedErrors("unavailable", 0, List.of()), null);
        }
    }

    interface ContextProbe {
        String inspect() throws Exception;
    }

    static JsonObject describe(String path, String sha256, EdtChangeSetService.CheckedErrors check,
            ContextProbe context) {
        JsonObject value = new JsonObject();
        value.addProperty("path", path);
        value.addProperty("sha256", sha256);
        value.addProperty("validation_status", check.status());
        if (!"completed".equals(check.status())) {
            boolean changed = "source_changed".equals(check.status()) || "stale_source".equals(check.status());
            return outcome(value, changed ? "source_changed" : "validation_unavailable",
                    changed ? "reread" : "recheck", changed
                            ? "Файл изменился. Приостановите запись и сверьте исходники с архитектором."
                            : "EDT не завершила проверку этой версии. Повторите get_diagnostics по файлу. "
                                    + "Если проверки по файлу нет или она снова недоступна, обратитесь к архитектору.");
        }
        value.addProperty("errors", check.errors().size());
        JsonArray rows = new JsonArray();
        for (var error : check.errors().stream().limit(10).toList()) {
            JsonObject row = new JsonObject();
            row.addProperty("line", error.line());
            row.addProperty("message", clipped(error.message()));
            row.addProperty("source", clipped(error.source()));
            row.addProperty("type", clipped(error.type()));
            rows.add(row);
        }
        value.add("diagnostics", rows);
        value.addProperty("truncated", rows.size() < check.errors().size());
        if (check.errors().isEmpty()) {
            return outcome(value, "validated", "verify", "Ошибок EDT нет. Продолжите назначенные проверки в 1С.");
        }
        if (check.errors().stream().anyMatch(WorkerBslValidation::missingTestSymbol)) {
            String state;
            try {
                state = context.inspect();
            } catch (EdtProjectContextService.ContextException unavailable) {
                value.addProperty("context_status", "unavailable");
                value.addProperty("context_error", unavailable.code);
                String reason = switch (unavailable.code) {
                    case "CONTEXT_PLUGIN_UNAVAILABLE" -> "В этой EDT недоступен плагин EDT Extension Tweaks.";
                    case "CONTEXT_PLUGIN_API_MISMATCH" -> "Версия EDT Extension Tweaks не поддерживает чтение связей.";
                    case "PROJECT_NOT_READY" -> "Проект ещё не готов к чтению связей.";
                    default -> "Не удалось проверить связи проекта в EDT.";
                };
                return outcome(value, "environment", "ask_architect", reason
                        + " Связь с YAxUnit не подтверждена. Попросите архитектора проверить окружение."
                        + " Оставьте код теста без изменений.");
            } catch (Exception | LinkageError unavailable) {
                if (unavailable instanceof InterruptedException) Thread.currentThread().interrupt();
                state = "unknown";
            }
            value.addProperty("context_status", state);
            return outcome(value, "project_context_mismatch".equals(state) ? "environment" : "dependency_unconfirmed",
                    "ask_architect", "EDT не разрешила символ YAxUnit. Сначала проверьте связи и готовность движка "
                            + "с архитектором. Не меняйте рабочий тест по одному сообщению об отсутствующем символе.");
        }
        return outcome(value, "source_diagnostics", "inspect_errors",
                "Сверьте ошибки со своей правкой. Проверьте незнакомое имя и тип в inspect_platform_reference, "
                + "если справка назначена. Исправьте подтверждённый дефект и повторите проверку.");
    }

    private static boolean missingTestSymbol(EdtChangeSetService.BslError error) {
        String msg = error.message().toLowerCase(Locale.ROOT);
        return (msg.contains("не определен") || msg.contains("не определён") || msg.contains("not defined")
                || msg.contains("undefined")) && YAX_SYMBOL.matcher(msg).find();
    }

    private static JsonObject outcome(JsonObject value, String kind, String action, String message) {
        value.addProperty("kind", kind);
        value.addProperty("next_action", action);
        value.addProperty("message", message);
        return value;
    }

    private static String clipped(String value) {
        if (value == null) return "";
        return value.length() <= 800 ? value : value.substring(0, 799) + "…";
    }
}
