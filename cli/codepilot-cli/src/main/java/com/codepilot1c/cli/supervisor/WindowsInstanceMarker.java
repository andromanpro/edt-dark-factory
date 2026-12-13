/* SPDX-License-Identifier: AGPL-3.0-only */
package com.codepilot1c.cli.supervisor;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

/** On Windows the JDK omits ProcessHandle.Info.commandLine(). Query only the marker, never log arguments. */
final class WindowsInstanceMarker {
    private WindowsInstanceMarker() { }

    static Optional<Boolean> matches(ProcessHandle process, String instanceId) {
        if (!System.getProperty("os.name", "").startsWith("Windows")) return Optional.empty();
        String root = System.getenv("SystemRoot");
        if (root == null || !process.isAlive()) return Optional.empty();
        var born = process.info().startInstant();
        if (born.isEmpty()) return Optional.empty();
        Process probe = null;
        try {
            String id = UUID.fromString(instanceId).toString();
            if (!id.equalsIgnoreCase(instanceId)) return Optional.of(false);
            Path shell = Path.of(root, "System32", "WindowsPowerShell", "v1.0", "powershell.exe");
            String script = "$ErrorActionPreference='Stop'; "
                    + "$p=Get-CimInstance -ClassName Win32_Process -Filter 'ProcessId=" + process.pid() + "'; "
                    + "if ([string]::IsNullOrWhiteSpace($p.CommandLine)) { exit 2 }; "
                    + "$tokens=$p.CommandLine -split '\\s+'; "
                    + "if (($tokens -contains '-Dcodepilot.instance.id=" + id + "') -and "
                    + "($tokens -contains '-Dcodepilot.instance.owner=cli')) { 'yes' } else { 'no' }";
            probe = new ProcessBuilder(shell.toString(), "-NoProfile", "-NonInteractive", "-WindowStyle", "Hidden",
                    "-Command", script).redirectError(ProcessBuilder.Redirect.DISCARD).start();
            if (!probe.waitFor(10, TimeUnit.SECONDS) || probe.exitValue() != 0
                    || !process.isAlive() || !born.equals(process.info().startInstant())) return Optional.empty();
            String result = new String(probe.getInputStream().readNBytes(16), StandardCharsets.US_ASCII).trim();
            return switch (result) {
                case "yes" -> Optional.of(true);
                case "no" -> Optional.of(false);
                default -> Optional.empty();
            };
        } catch (IOException | SecurityException | IllegalArgumentException ignored) {
            return Optional.empty();
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            return Optional.empty();
        } finally {
            if (probe != null && probe.isAlive()) probe.destroyForcibly();
        }
    }
}
