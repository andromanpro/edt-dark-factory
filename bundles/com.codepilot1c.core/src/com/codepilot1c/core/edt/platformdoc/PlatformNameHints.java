// SPDX-License-Identifier: AGPL-3.0-only
package com.codepilot1c.core.edt.platformdoc;

import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** Bounded spelling hints drawn only from the selected EDT index or the resolved receiver. */
final class PlatformNameHints {
    private static final int LIMIT = 5;
    private final String query;
    private final Map<String, Integer> scores = new LinkedHashMap<>();

    PlatformNameHints(String name) {
        this.query = name == null ? "" : name.trim().toLowerCase(Locale.ROOT);
    }

    boolean relevant(String name) {
        return name != null && name.length() >= 3 && name.length() <= 96
                && query.length() >= 3 && query.length() <= 96
                && Character.toLowerCase(name.charAt(0)) == query.charAt(0);
    }

    void consider(String name) {
        if (!relevant(name)) return;
        String candidate = name.toLowerCase(Locale.ROOT);
        if (candidate.equals(query)) return;
        int difference = Math.abs(candidate.length() - query.length());
        int score;
        if (query.startsWith(candidate) || candidate.startsWith(query)) {
            score = 20 + difference;
        } else {
            if (difference > 2) return;
            int edits = distance(candidate);
            if (edits > (query.length() < 5 ? 1 : 2)) return;
            score = edits;
        }
        scores.put(name, score);
        if (scores.size() > LIMIT) scores.remove(scores.keySet().stream().max(order()).orElseThrow());
    }

    private Comparator<String> order() {
        return Comparator.<String>comparingInt(scores::get).thenComparingInt(this::unmatchedSuffix)
                .thenComparing(Comparator.naturalOrder());
    }
    private int unmatchedSuffix(String candidate) {
        String normalized = candidate.toLowerCase(Locale.ROOT);
        int i = 0;
        while (i < query.length() && i < normalized.length() && query.charAt(i) == normalized.charAt(i)) i++;
        return query.length() - i;
    }
    List<String> names() { return scores.keySet().stream().sorted(order()).toList(); }

    private int distance(String candidate) {
        int[] row = new int[candidate.length() + 1];
        for (int i = 0; i < row.length; i++) row[i] = i;
        for (int i = 1; i <= query.length(); i++) {
            int diagonal = row[0];
            row[0] = i;
            for (int j = 1; j < row.length; j++) {
                int prev = row[j];
                row[j] = Math.min(Math.min(row[j - 1], prev) + 1,
                        diagonal + (query.charAt(i - 1) == candidate.charAt(j - 1) ? 0 : 1));
                diagonal = prev;
            }
        }
        return row[candidate.length()];
    }
}
