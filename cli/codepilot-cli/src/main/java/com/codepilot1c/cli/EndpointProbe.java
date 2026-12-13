/* SPDX-License-Identifier: AGPL-3.0-only */
package com.codepilot1c.cli;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.net.URI;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;

/** Injectable health probe for the local MCP host. */
@FunctionalInterface
public interface EndpointProbe {
    ProbeResult probe(URI endpoint);

    record ProbeResult(boolean reachable, int httpStatus, String detail) { }

    /** Older hosts can ignore query parameters. They may not certify a named project. */
    static ProbeResult interpret(URI uri, int status, String body) {
        String query = uri.getRawQuery();
        String requested = query == null ? null : URLDecoder.decode(query.substring("project=".length()), StandardCharsets.UTF_8);
        boolean success = status >= 200 && status < 300;
        if (success && requested == null) return new ProbeResult(true, status, "HTTP " + status);
        try {
            JsonObject response = JsonParser.parseString(body).getAsJsonObject();
            if (requested != null && (!response.has("scopeProject")
                    || !requested.equals(response.get("scopeProject").getAsString()))) {
                return new ProbeResult(false, status, "The EDT host does not confirm the requested project");
            }
            var waiting = new ArrayList<String>();
            boolean named = false;
            for (var item : response.getAsJsonArray("projects")) {
                var row = item.getAsJsonObject();
                String name = row.get("name").getAsString();
                String state = row.get("state").getAsString();
                if (name.equals(requested)) named = true;
                if (!state.equals("ready")) waiting.add(name + "=" + state);
            }
            waiting.sort(String::compareTo);
            boolean ready = success && named && waiting.isEmpty() && response.get("ready").getAsBoolean()
                    && "ready".equals(response.get("services").getAsString());
            String reason = response.has("reason") ? response.get("reason").getAsString() : "";
            String detail = ready ? "Ready: " + requested
                    : "HTTP " + status + " " + reason + " " + String.join(", ", waiting);
            return new ProbeResult(ready, status, detail.strip());
        } catch (RuntimeException invalid) {
            return new ProbeResult(false, status, "HTTP " + status + ": missing readiness details");
        }
    }

    static EndpointProbe javaHttpClient() {
        HttpClient client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(1)).build();
        return endpoint -> {
            try {
                URI health = "/health/ready".equals(endpoint.getPath()) ? endpoint : endpoint.resolve("/health/ready");
                HttpRequest request = HttpRequest.newBuilder(health).timeout(Duration.ofSeconds(2)).GET().build();
                var response = client.send(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
                return interpret(health, response.statusCode(), response.body());
            } catch (InterruptedException exception) {
                Thread.currentThread().interrupt();
                return new ProbeResult(false, 0, "interrupted");
            } catch (Exception exception) {
                return new ProbeResult(false, 0, exception.getClass().getSimpleName());
            }
        };
    }
}
