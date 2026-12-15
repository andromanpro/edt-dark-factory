// SPDX-License-Identifier: AGPL-3.0-only
package com.codepilot1c.core.agent.worker;

import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

import com.codepilot1c.core.skills.SkillCatalog;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;

/** Scores only the exact, read-only bytes pinned by the architect. Never scans a workspace. */
final class WorkerContextSelection {
    private static final Pattern WORD = Pattern.compile("[\\p{L}\\p{N}]{3,80}");
    private static final Set<String> STOP = Set.of("что", "это", "для", "как", "или", "при", "надо", "нужно",
            "добавить", "исправить", "сделать", "проверить", "the", "and", "for", "with", "this", "from");
    private static final Pattern SENSITIVE = Pattern.compile(
            "(?iu)(?:password|пароль|secret|api[_-]?key|токен|token)\\s*[:=]|bearer\\s+|-----BEGIN .*PRIVATE KEY");
    private static final int MAX_SOURCE_BYTES = 2 * 1024 * 1024;
    private static final int MAX_TEXT = 1000;
    private static final int MAX_SELECTION = 6;
    private final Set<String> words;
    private final List<Match> matches = new ArrayList<>();
    private record Match(int score, int firstLine, String id, String group, String hash, String text) { }

    WorkerContextSelection(String query) {
        var terms = new LinkedHashSet<String>();
        var tokens = WORD.matcher(normalize(query));
        while (tokens.find() && terms.size() < 36) {
            var word = tokens.group();
            if (!STOP.contains(word)) terms.add(word);
        }
        this.words = Set.copyOf(terms);
    }

    private static String normalize(String text) {
        return text.toLowerCase(Locale.ROOT).replace('ё','е');
    }

    void source(WorkerContextEvidence.Source source, byte[] bytes) {
        String path = normalize(source.path());
        if (bytes.length > MAX_SOURCE_BYTES || !path.matches(".*\\.(bsl|md|txt|feature|os)")) return;
        try {
            var body = StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes)).toString();
            if (body.indexOf('\0') >= 0) return;
            String group = path.endsWith(".feature") ? "scenario" : path.endsWith(".md") || path.endsWith(".txt")
                    ? "documentation" : path.contains("тест") || path.contains("test") ? "test" : "source";
            select(source.id(), group, source.sha256(), body);
        } catch (CharacterCodingException binary) {
            // The assignment can contain non-text evidence. Never guess its encoding.
        }
    }

    void skill(SkillCatalog.Material material) {
        select(material.name() + "/" + material.resource(), "skill", material.sha256(), material.text());
    }

    private void select(String id, String group, String hash, String body) {
        if (words.isEmpty() || body.isBlank()) return;
        int best = 0, index = -1;
        String[] lines = body.split("\\R", -1);
        for (int i = 0; i < lines.length; i++) {
            if (lines[i].length() > MAX_TEXT || lines[i].isBlank()) continue;
            String line = normalize(lines[i]);
            int score = 0;
            for (String word : words) {
                if (line.contains(word)) score += 4;
                else if (word.length() > 5 && line.contains(word.substring(0, word.length() - 2))) score++;
            }
            if (score > 0 && (line.contains("экспорт") || line.contains(" export") || line.contains("&вместо"))) score++;
            if (score > best) { best = score; index = i; }
        }
        if (index < 0) return;
        int first = index;
        int end = index + 1;
        int size = lines[index].length();
        while (first > 0 && index - first < 2 && size + 1 + lines[first - 1].length() <= MAX_TEXT) {
            size += 1 + lines[--first].length();
        }
        while (end < lines.length && end - index <= 4 && size + 1 + lines[end].length() <= MAX_TEXT) {
            size += 1 + lines[end++].length();
        }
        String text = String.join("\n", java.util.Arrays.copyOfRange(lines, first, end));
        if (!SENSITIVE.matcher(text).find()) matches.add(new Match(best, first + 1, id, group, hash, text));
    }

    JsonArray select() {
        var result = new JsonArray();
        matches.sort(Comparator.comparingInt(Match::score).reversed().thenComparing(Match::id));
        Set<String> groups = new LinkedHashSet<>(), hashes = new LinkedHashSet<>();
        for (boolean preferDiversity : List.of(true, false)) {
            for (Match hit : matches) {
                if (result.size() >= MAX_SELECTION) return result;
                if (preferDiversity && groups.contains(hit.group()) || !hashes.add(hit.hash())) continue;
                groups.add(hit.group());
                JsonObject item = new JsonObject();
                item.addProperty("source_id", hit.id());
                item.addProperty("kind", hit.group());
                item.addProperty("sha256", hit.hash());
                item.addProperty("first_line", hit.firstLine());
                item.addProperty("excerpt", hit.text());
                result.add(item);
            }
        }
        return result;
    }
}
