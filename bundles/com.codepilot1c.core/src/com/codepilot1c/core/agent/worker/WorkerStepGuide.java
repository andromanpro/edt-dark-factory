/* SPDX-License-Identifier: AGPL-3.0-only */
package com.codepilot1c.core.agent.worker;

import com.codepilot1c.runtime.agent.ToolExecutionResult;
import com.google.gson.JsonObject;

/** Per-attempt guidance. Count different model turns, not parallel tools in one reply. */
final class WorkerStepGuide {
    private int deniedTurn = -1;
    private int misses;
    private JsonObject denied;
    private int lookupTurn = -1;
    private int lookups;
    private final int budget;
    private final boolean editable;
    private final boolean canAsk;

    WorkerStepGuide(int budget, boolean editable, boolean canAsk) {
        this.budget = budget;
        this.editable = editable;
        this.canAsk = canAsk;
    }

    synchronized boolean repeatedMissingPath(int turn, String name, JsonObject args) {
        return canAsk && "get_diagnostics".equals(name) && deniedTurn < turn
                && misses >= 2 && denied != null && denied.equals(args);
    }

    synchronized ToolExecutionResult observe(int turn, String name, JsonObject args, ToolExecutionResult result) {
        if (result == null || ToolExecutionResult.RETURN_CONTROL.equals(result.code())) return result;
        if ("get_diagnostics".equals(name) && result.error()
                && "WORKER_DIAGNOSTIC_PATH_REQUIRED".equals(result.code())) {
            if (turn != deniedTurn) {
                misses = deniedTurn + 1 == turn && args.equals(denied) ? misses + 1 : 1;
                deniedTurn = turn;
                denied = args.deepCopy();
            }
        } else {
            denied = null;
            misses = 0;
        }
        if ("inspect_platform_reference".equals(name)) {
            if (lookupTurn != turn) {
                lookups = lookupTurn + 1 == turn ? lookups + 1 : 1;
                lookupTurn = turn;
            }
        } else if (lookupTurn != turn) {
            lookups = 0;
        }
        if (!"get_diagnostics".equals(name) && !"inspect_platform_reference".equals(name)
                && !"read_file".equals(name)) return result;
        if (budget <= 0 || turn >= budget) return result;
        String suffix = " До лимита осталось ответов: " + (budget - turn) + " из " + budget + ".";
        if (misses >= 2) {
            suffix += " Измените аргументы. Для scope=file или module передайте path."
                    + (canAsk ? " При том же отказе управление вернётся архитектору." : "");
        }
        if (editable && (lookups >= 2 || budget - turn <= 3)) {
            suffix += " Отложите необязательные поиски. Если данных достаточно, передайте решение сейчас."
                    + " Оставьте шаги на проверку и исправление."
                    + (canAsk ? " Если без уточнения работать нельзя, вызовите ask_architect." : "");
        }
        return new ToolExecutionResult(result.error(), result.code(), result.message() + suffix, result.data());
    }

    static JsonObject diagnosticQuestion() {
        var q = new JsonObject();
        q.addProperty("reason", "missing_information");
        q.addProperty("question", "Какой назначенный путь передать в get_diagnostics?");
        q.addProperty("evidence", "Хост остановил третий одинаковый запрос без path после двух подсказок в разных ответах.");
        q.addProperty("impact", "Проверка выбранного файла не запущена.");
        q.addProperty("options", "Уточнить путь относительно проекта или явно проверить весь назначенный проект.");
        q.addProperty("partial_work", "Статус правок и проверок нужно сверить по квитанциям задания.");
        ArchitectQuestionTool.validate(q);
        return q;
    }
}