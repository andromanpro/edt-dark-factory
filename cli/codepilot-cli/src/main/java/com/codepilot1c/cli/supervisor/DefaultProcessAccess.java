/* SPDX-License-Identifier: AGPL-3.0-only */
package com.codepilot1c.cli.supervisor;

import java.io.IOException;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

/** Java ProcessBuilder/ProcessHandle adapters for production supervision. */
public final class DefaultProcessAccess implements ProcessLauncher, ProcessHandleLookup {
    @Override public ProcessHandleFacade start(List<String> command, Path stdout, Path stderr) throws IOException {
        ProcessBuilder builder = new ProcessBuilder(command);
        builder.redirectOutput(ProcessBuilder.Redirect.appendTo(stdout.toFile()));
        builder.redirectError(ProcessBuilder.Redirect.appendTo(stderr.toFile()));
        return new JavaProcessHandle(builder.start().toHandle());
    }

    @Override public Optional<ProcessHandleFacade> find(long pid) {
        return ProcessHandle.of(pid).map(JavaProcessHandle::new);
    }

    private record JavaProcessHandle(ProcessHandle delegate) implements ProcessHandleFacade {
        @Override public long pid() { return delegate.pid(); }
        @Override public boolean isAlive() { return delegate.isAlive(); }
        @Override public long cpuMillis() {
            try (var children = delegate.children()) {
                return java.util.stream.Stream.concat(java.util.stream.Stream.of(delegate), children)
                        .map(ProcessHandle::info).map(ProcessHandle.Info::totalCpuDuration)
                        .flatMap(Optional::stream).mapToLong(java.time.Duration::toMillis)
                        .reduce(Long::sum).orElse(-1);
            } catch (SecurityException unavailable) {
                return -1;
            }
        }
        @Override public List<ProcessHandleFacade> children() {
            try (var stream = delegate.children()) {
                return stream.<ProcessHandleFacade>map(JavaProcessHandle::new).toList();
            } catch (SecurityException unavailable) {
                return List.of();
            }
        }
        @Override public Optional<Boolean> hasInstanceMarker(String id) {
            return ProcessHandleFacade.super.hasInstanceMarker(id).or(() -> WindowsInstanceMarker.matches(delegate, id));
        }
        @Override public boolean destroy() { return delegate.destroy(); }
        @Override public boolean destroyForcibly() { return delegate.destroyForcibly(); }
        @Override public Optional<String> commandLine() { return delegate.info().commandLine(); }
        @Override public Optional<Instant> startInstant() { return delegate.info().startInstant(); }
    }
}
