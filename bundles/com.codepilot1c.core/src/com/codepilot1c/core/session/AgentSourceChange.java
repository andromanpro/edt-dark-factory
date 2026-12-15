// SPDX-License-Identifier: AGPL-3.0-only
package com.codepilot1c.core.session;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.Objects;

import org.eclipse.core.resources.IFile;

/** Local review evidence derived from the arguments of a completed write. */
public record AgentSourceChange(String project, String projectLocation, String path,
        String before, String after, boolean excerpt, String beforeSha256, String afterSha256) {
    public AgentSourceChange(String project, String projectLocation, String path,
            String before, String after, boolean excerpt) {
        this(project, projectLocation, path, before, after, excerpt,
                excerpt ? null : digest(before), excerpt ? null : digest(after));
    }

    private static String digest(String text) {
        if (text == null) return null;
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(text.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException(impossible);
        }
    }

    private static final int TEXT_LIMIT = 8_000;
    private static final int CONTEXT = 500;

    public static AgentSourceChange forFile(IFile file, String before, String after) {
        var project = file.getProject();
        if (project == null || project.getLocationURI() == null || file.getProjectRelativePath() == null
                || Objects.equals(before, after)) {
            return null;
        }
        return of(project.getName(), project.getLocationURI().toString(),
                file.getProjectRelativePath().toPortableString(), before, after);
    }

    public static AgentSourceChange of(String project, String projectLocation, String path,
            String before, String after) {
        if (Objects.equals(before, after)) {
            return null;
        }
        boolean excerpt = length(before) > TEXT_LIMIT || length(after) > TEXT_LIMIT;
        if (!excerpt) {
            return new AgentSourceChange(project, projectLocation, path, before, after, false);
        }
        int start = 0;
        if (before != null && after != null) {
            int common = 0;
            int size = Math.min(before.length(), after.length());
            while (common < size && before.charAt(common) == after.charAt(common)) {
                common++;
            }
            start = Math.max(0, common - CONTEXT);
        }
        return new AgentSourceChange(project, projectLocation, path, clip(before, start), clip(after, start), true,
                digest(before), digest(after));
    }

    private static int length(String value) {
        return value == null ? 0 : value.length();
    }

    private static String clip(String value, int start) {
        if (value == null) {
            return null;
        }
        int end = Math.min(value.length(), start + TEXT_LIMIT);
        return (start > 0 ? "…\n" : "") + value.substring(start, end) + (end < value.length() ? "\n…" : "");
    }
}
