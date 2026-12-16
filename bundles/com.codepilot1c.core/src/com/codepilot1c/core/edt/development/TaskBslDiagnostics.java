// SPDX-License-Identifier: AGPL-3.0-only
package com.codepilot1c.core.edt.development;

import java.util.Map;
import java.util.function.BiFunction;

import org.eclipse.core.resources.IFile;
import org.eclipse.core.resources.ResourcesPlugin;
import org.eclipse.core.runtime.Platform;
import org.osgi.framework.Bundle;
import org.osgi.framework.FrameworkUtil;

import com.google.gson.Gson;
import com.google.gson.JsonObject;

/** Optional, opt-in connector service. A missing or late report is never a clean check. */
public final class TaskBslDiagnostics {
    private static final String PROVIDER = "com.github.malikov-pro.dt.bsl.lspconnector";
    private TaskBslDiagnostics() {}

    public static boolean enabled() {
        return Boolean.getBoolean("codepilot.bsl.taskValidation");
    }

    private static JsonObject status(String value) {
        var result = new JsonObject();
        result.addProperty("status", value);
        return result;
    }

    /** The caller must pass the path already resolved and authorised by the EDT tool. */
    @SuppressWarnings("unchecked")
    public static JsonObject inspect(String path, String expected) {
        if (!enabled()) return status("disabled");
        try {
            var resource = ResourcesPlugin.getWorkspace().getRoot().findMember(path);
            if (!(resource instanceof IFile file) || !file.isAccessible()
                    || !"bsl".equalsIgnoreCase(file.getFileExtension())) return status("not_bsl");
            var bundle = Platform.getBundle(PROVIDER);
            if (bundle == null) return status("no_connector");
            if (bundle.getState() != Bundle.ACTIVE) bundle.start(Bundle.START_TRANSIENT);
            var context = FrameworkUtil.getBundle(TaskBslDiagnostics.class).getBundleContext();
            var providers = context.getServiceReferences(BiFunction.class, "(bsl.task.diagnostics=v1)");
            for (var ref : providers) {
                if (ref.getBundle() != bundle) continue;
                var service = context.getService(ref);
                if (service == null) continue;
                try {
                    var check = (BiFunction<IFile, String, Map<String, Object>>) service;
                    var report = new Gson().toJsonTree(check.apply(file, expected == null ? "" : expected)).getAsJsonObject();
                    if (!report.has("status")) return status("invalid_report");
                    if ("completed".equals(report.get("status").getAsString())
                            && (!report.has("sha256") || !report.has("errors") || !report.has("diagnostics") || !report.has("total")
                            || !report.get("sha256").getAsString().matches("[a-f0-9]{64}"))) return status("invalid_report");
                    return report;
                } finally {
                    context.ungetService(ref);
                }
            }
            return status("service_unavailable");
        } catch (Exception | LinkageError failure) {
            return status("unavailable");
        }
    }

    public static String summary(JsonObject report) {
        String state = report.get("status").getAsString();
        if (!"completed".equals(state)) return "BSL LS не подтвердил проверку файла (" + state + ").";
        return "BSL LS проверил сохранённый модуль. Ошибок " + report.get("errors").getAsInt()
                + ", всего замечаний " + report.get("total").getAsInt() + ".";
    }

    static JsonObject combine(JsonObject edt, JsonObject report) {
        var result = edt.deepCopy();
        result.add("bsl_ls", report.deepCopy());
        if (!"validated".equals(result.get("kind").getAsString())) return result;
        String state = report.has("status") ? report.get("status").getAsString() : "invalid_report";
        boolean changed = "source_changed".equals(state)
                || "completed".equals(state) && (!report.has("sha256") || !result.get("sha256").equals(report.get("sha256")));
        if (changed) {
            result.addProperty("kind", "source_changed");
            result.addProperty("next_action", "reread");
            result.addProperty("message", "Проверка BSL LS относится к другой версии. Перечитайте модуль.");
        } else if (!"completed".equals(state) || !report.has("errors") || !report.has("diagnostics")) {
            result.addProperty("kind", "validation_unavailable");
            result.addProperty("next_action", "recheck");
            result.addProperty("message", "BSL LS не подтвердил проверку. Повторите get_diagnostics по этому файлу.");
        } else if (report.get("errors").getAsInt() > 0) {
            result.addProperty("kind", "source_diagnostics");
            result.addProperty("next_action", "inspect_errors");
            result.addProperty("errors", report.get("errors").getAsInt());
            result.add("diagnostics", report.getAsJsonArray("diagnostics").deepCopy());
            result.addProperty("message", "Исправьте ошибки BSL LS и повторите проверку.");
        }
        return result;
    }
}
