package com.codepilot1c.core.mcp.host;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Immutable readiness result shared by the MCP initialize metadata and HTTP
 * readiness endpoint.
 */
public record McpReadiness(
        boolean ready,
        String reason,
        String services,
        List<ProjectReadiness> projects) {

    public static final String PENDING_PROJECTS = "projects: semantic project readiness is still pending";

    public McpReadiness forFamily(List<String> required) {
        if (required == null || required.isEmpty()) return notReady("projectStatus: missing family");
        var selected = projects.stream().filter(p -> required.contains(p.name())).toList();
        if (!ready && !(PENDING_PROJECTS.equals(reason) && "starting".equals(services))) {
            return new McpReadiness(false, reason, services, selected);
        }
        if (required.stream().anyMatch(name -> selected.stream().filter(p -> p.name().equals(name)).count() != 1)) {
            return starting("projectStatus: missing or ambiguous dependency", selected);
        }
        return selected.stream().allMatch(item -> "ready".equals(item.state()))
                ? available(selected) : starting(PENDING_PROJECTS, selected);
    }

    private static final Set<String> VALID_SERVICE_STATES = Set.of("ready", "starting", "degraded"); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$

    public McpReadiness {
        reason = reason == null ? "" : reason;
        services = normalizeServiceState(services);
        projects = projects == null ? List.of() : List.copyOf(projects);
        if (ready) {
            reason = "";
        }
    }

    public static McpReadiness available() {
        return available(List.of());
    }

    public static McpReadiness available(List<ProjectReadiness> projects) {
        return new McpReadiness(true, "", //$NON-NLS-1$
                "ready", //$NON-NLS-1$
                projects);
    }

    public static McpReadiness notReady(String reason) {
        return notReady(reason, List.of());
    }

    public static McpReadiness notReady(String reason, List<ProjectReadiness> projects) {
        return new McpReadiness(false, reason,
                "degraded", //$NON-NLS-1$
                projects);
    }

    public static McpReadiness starting(String reason) {
        return starting(reason, List.of());
    }

    public static McpReadiness starting(String reason, List<ProjectReadiness> projects) {
        return new McpReadiness(false, reason,
                "starting", //$NON-NLS-1$
                projects);
    }

    /**
     * Returns the stable JSON shape used in the experimental MCP block.
     */
    public Map<String, Object> asMetadata() {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("services", services); //$NON-NLS-1$
        payload.put("projects", projects.stream().map(ProjectReadiness::asMap).collect(Collectors.toList())); //$NON-NLS-1$
        payload.put("status", ready ? "ready" : "not_ready"); //$NON-NLS-1$ //$NON-NLS-2$
        payload.put("ready", Boolean.valueOf(ready)); //$NON-NLS-1$
        if (!ready) {
            payload.put("reason", reason); //$NON-NLS-1$
        }
        return payload;
    }

    /**
     * Returns the stable JSON shape used by GET /health/ready.
     */
    public Map<String, Object> asHealthResponse() {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("status", ready ? "ready" : "not_ready"); //$NON-NLS-1$ //$NON-NLS-2$
        payload.put("ready", Boolean.valueOf(ready)); //$NON-NLS-1$
        if (!ready) {
            payload.put("reason", reason); //$NON-NLS-1$
        }
        // Staged detail: a CLI must be able to tell "host not up" apart from "host up,
        // project still building" without ever treating liveness as success.
        payload.put("services", services); //$NON-NLS-1$
        payload.put("projects", projects.stream().map(ProjectReadiness::asMap).collect(Collectors.toList())); //$NON-NLS-1$
        return payload;
    }

    private static String normalizeServiceState(String value) {
        if (!VALID_SERVICE_STATES.contains(value)) {
            throw new IllegalArgumentException("Invalid services readiness state"); //$NON-NLS-1$
        }
        return value;
    }
}
