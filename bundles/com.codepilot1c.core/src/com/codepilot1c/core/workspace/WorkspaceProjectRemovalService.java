package com.codepilot1c.core.workspace;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.LongSupplier;
import java.util.function.Predicate;

import org.eclipse.core.resources.IFile;
import org.eclipse.core.resources.IProject;
import org.eclipse.core.resources.IResource;
import org.eclipse.core.resources.IWorkspace;
import org.eclipse.core.resources.ResourcesPlugin;
import org.eclipse.core.runtime.CoreException;
import org.eclipse.core.runtime.NullProgressMonitor;
import org.eclipse.core.runtime.OperationCanceledException;
import org.eclipse.ui.IEditorPart;
import org.eclipse.ui.PlatformUI;

import com._1c.g5.v8.dt.core.platform.IDependentProject;
import com._1c.g5.v8.dt.core.platform.IExtensionProject;
import com._1c.g5.v8.dt.core.platform.IExternalObjectProject;
import com._1c.g5.v8.dt.core.platform.IV8Project;
import com.codepilot1c.core.edt.metadata.EdtMetadataGateway;

/** Closes or unregisters a project in Eclipse while preserving its source files. */
public class WorkspaceProjectRemovalService {
    private static final long ADMISSION_TIMEOUT_NANOS = TimeUnit.SECONDS.toNanos(10);
    private static final long NATIVE_DEACTIVATION_TIMEOUT_NANOS = TimeUnit.SECONDS.toNanos(10);
    private final LongSupplier nanoTime;
    private final Predicate<IProject> nativeProjectRegistered;

    public record Result(String status, String projectName, String location, boolean registered,
            boolean open, boolean canRemove, List<String> blockers, boolean sourceFilesPreserved) { }

    public record CloseResult(String status, String projectName, String location, boolean registered,
            boolean open, boolean canClose, List<String> blockers, boolean sourceFilesPreserved) { }

    private enum Operation {
        REMOVE("removal", "removed", "Eclipse unregistered the project"),
        CLOSE("closure", "closed", "Eclipse closed the project");

        private final String label;
        private final String status;
        private final String nativeProgress;

        Operation(String label, String status, String nativeProgress) {
            this.label = label;
            this.status = status;
            this.nativeProgress = nativeProgress;
        }
    }

    public WorkspaceProjectRemovalService() {
        this(System::nanoTime, project -> new EdtMetadataGateway().getV8ProjectManager()
                .getProjects(IV8Project.class).stream().anyMatch(nativeProject -> project.equals(nativeProject.getProject())));
    }

    WorkspaceProjectRemovalService(LongSupplier nanoTime, Predicate<IProject> nativeProjectRegistered) {
        this.nanoTime = nanoTime;
        this.nativeProjectRegistered = nativeProjectRegistered;
    }

    public Result remove(String name, boolean dryRun, String expectedLocation) throws CoreException {
        return remove(ResourcesPlugin.getWorkspace(), name, dryRun, expectedLocation);
    }

    public Result remove(IWorkspace workspace, String name, boolean dryRun, String expectedLocation)
            throws CoreException {
        return change(workspace, name, dryRun, expectedLocation, Operation.REMOVE);
    }

    public CloseResult close(String name, boolean dryRun, String expectedLocation) throws CoreException {
        return close(ResourcesPlugin.getWorkspace(), name, dryRun, expectedLocation);
    }

    public CloseResult close(IWorkspace workspace, String name, boolean dryRun, String expectedLocation)
            throws CoreException {
        Result result = change(workspace, name, dryRun, expectedLocation, Operation.CLOSE);
        return new CloseResult(result.status(), result.projectName(), result.location(), result.registered(),
                result.open(), result.canRemove(), result.blockers(), result.sourceFilesPreserved());
    }

    private Result change(IWorkspace workspace, String name, boolean dryRun, String expectedLocation,
            Operation operation) throws CoreException {
        if (workspace == null || name == null || name.isBlank()
                || !workspace.validateName(name, IResource.PROJECT).isOK()) {
            throw new IllegalArgumentException("An exact valid workspace project name is required");
        }
        long started = nanoTime.getAsLong();
        IProject project = workspace.getRoot().getProject(name);
        boolean close = operation == Operation.CLOSE;
        Result before = close ? inspect(project, true) : inspect(project);
        if (dryRun || !before.registered() || close && !before.open()) {
            return before;
        }
        if (expectedLocation == null || expectedLocation.isBlank()
                || !Path.of(before.location()).equals(Path.of(expectedLocation).toAbsolutePath().normalize())) {
            throw new IllegalArgumentException("expected_location must match the location returned by dry_run");
        }
        if (!before.canRemove()) {
            throw new IllegalStateException("Project " + operation.label + " blocked: "
                    + String.join("; ", before.blockers()));
        }
        var admission = new NullProgressMonitor() {
            private volatile boolean mutationStarted;

            @Override public boolean isCanceled() {
                return super.isCanceled()
                        || !mutationStarted && nanoTime.getAsLong() - started >= ADMISSION_TIMEOUT_NANOS;
            }

            void startMutation() {
                if (isCanceled()) {
                    throw new OperationCanceledException();
                }
                mutationStarted = true;
            }

            boolean mutationStarted() {
                return mutationStarted;
            }
        };
        var rule = close ? workspace.getRuleFactory().modifyRule(project) : workspace.getRoot();
        try {
            workspace.run(monitor -> {
                Result current = close ? inspect(project, true) : inspect(project);
                if (!current.registered() || !before.location().equals(current.location())) {
                    throw new IllegalStateException("Project changed after inspection; repeat dry_run");
                }
                if (close && !current.open()) {
                    return;
                }
                if (!current.canRemove()) {
                    throw new IllegalStateException("Project changed after inspection; repeat dry_run");
                }
                // Expire an unstarted request even if the scheduling rule became available at the deadline.
                admission.startMutation();
                if (close) {
                    project.close(monitor);
                } else {
                    project.delete(false, false, monitor);
                }
            }, rule, IWorkspace.AVOID_UPDATE, admission);
        } catch (OperationCanceledException cancelled) {
            if (admission.mutationStarted()) {
                throw cancelled;
            }
            throw new IllegalStateException("Workspace admission cancelled before project " + operation.label
                    + "; repeat dry_run", cancelled);
        }
        // EDT processes the Eclipse resource change asynchronously. Release the rule before waiting.
        awaitNativeDeactivation(project, operation);
        if (project.exists() != close || project.isOpen()
                || !Files.isRegularFile(Path.of(before.location(), ".project"))) {
            throw new IllegalStateException("Project " + operation.label
                    + " postcondition failed: registration, open state or source state differs");
        }
        return new Result(operation.status, name, before.location(), close, false, false, List.of(), true);
    }

    private void awaitNativeDeactivation(IProject project, Operation operation) {
        long started = nanoTime.getAsLong();
        while (nativeProjectRegistered.test(project)) {
            if (nanoTime.getAsLong() - started >= NATIVE_DEACTIVATION_TIMEOUT_NANOS) {
                throw new IllegalStateException(operation.nativeProgress + ", but EDT still reports it after "
                        + operation.label);
            }
            try {
                Thread.sleep(50);
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException(operation.nativeProgress + ", but waiting for EDT was interrupted",
                        interrupted);
            }
        }
    }

    protected Result inspect(IProject project) throws CoreException {
        return inspect(project, false);
    }

    private Result inspect(IProject project, boolean close) throws CoreException {
        if (!project.exists()) {
            return new Result("not_found", project.getName(), "", false, false, false, List.of(), true);
        }
        if (project.getLocation() == null) {
            throw new IllegalStateException("Project has no local location; workspace mutation is not supported");
        }
        String location = project.getLocation().toFile().toPath().toAbsolutePath().normalize().toString();
        if (close && !project.isOpen()) {
            boolean retained = Files.isRegularFile(Path.of(location, ".project"));
            return new Result("already_closed", project.getName(), location, true, false, false,
                    retained ? List.of() : List.of("Source .project file is unavailable"), retained);
        }
        TreeSet<String> blockers = new TreeSet<>();
        for (IProject referring : project.getReferencingProjects()) {
            if (referring.exists() && (!close || referring.isOpen())) {
                blockers.add("Referenced by project: " + referring.getName());
            }
        }
        blockers.addAll(close ? additionalBlockers(project, true) : additionalBlockers(project));
        if (!Files.isRegularFile(Path.of(location, ".project"))) {
            blockers.add("Source .project file is unavailable");
        }
        return new Result("preview", project.getName(), location, true, project.isOpen(),
                blockers.isEmpty(), List.copyOf(blockers), true);
    }

    /** Runtime checks are injectable so tests can drive the real removal algorithm headlessly. */
    protected List<String> additionalBlockers(IProject project) throws CoreException {
        return additionalBlockers(project, false);
    }

    protected List<String> additionalBlockers(IProject project, boolean openDependentsOnly) throws CoreException {
        List<String> blockers = new ArrayList<>();
        var manager = new EdtMetadataGateway().getV8ProjectManager();
        for (IExtensionProject extension : manager.getProjects(IExtensionProject.class)) {
            if (project.equals(extension.getParentProject()) && extension.getProject().exists()
                    && (!openDependentsOnly || extension.getProject().isOpen())) {
                blockers.add("Base configuration of extension: " + extension.getProject().getName());
            }
        }
        if (openDependentsOnly) {
            for (IExternalObjectProject external : manager.getProjects(IExternalObjectProject.class)) {
                if (external.getProject().isOpen() && IDependentProject.isDependent(external, project)) {
                    blockers.add("Base configuration of external project: " + external.getProject().getName());
                }
            }
        }
        blockers.addAll(unsavedEditors(Set.of(project.getName()), false, openDependentsOnly));
        return blockers;
    }

    static List<String> unsavedEditors(Set<String> projects, boolean includeProjectName) {
        return unsavedEditors(projects, includeProjectName, false);
    }

    private static List<String> unsavedEditors(Set<String> projects, boolean includeProjectName,
            boolean boundedWait) {
        if (!PlatformUI.isWorkbenchRunning()) {
            return List.of();
        }
        var display = PlatformUI.getWorkbench().getDisplay();
        if (!boundedWait || display.getThread() == Thread.currentThread()) {
            List<String> blockers = new ArrayList<>();
            display.syncExec(() -> blockers.addAll(dirtyEditorBlockers(projects, includeProjectName)));
            return blockers;
        }

        // The workbench may itself be waiting for a workspace rule.
        var editorBlockers = new CompletableFuture<List<String>>();
        display.asyncExec(() -> {
            try {
                editorBlockers.complete(dirtyEditorBlockers(projects, includeProjectName));
            } catch (RuntimeException error) {
                editorBlockers.completeExceptionally(error);
            }
        });
        try {
            return editorBlockers.get(2, TimeUnit.SECONDS);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Unsaved editors could not be checked", interrupted);
        } catch (ExecutionException | TimeoutException error) {
            throw new IllegalStateException("Unsaved editors could not be checked; repeat dry_run", error);
        }
    }

    private static List<String> dirtyEditorBlockers(Set<String> projects, boolean includeProjectName) {
        List<String> blockers = new ArrayList<>();
        for (var window : PlatformUI.getWorkbench().getWorkbenchWindows()) {
            for (var page : window.getPages()) {
                for (IEditorPart editor : page.getDirtyEditors()) {
                    IFile file = editor.getEditorInput().getAdapter(IFile.class);
                    if (file != null && projects.contains(file.getProject().getName())) {
                        String owner = includeProjectName ? file.getProject().getName() + ": " : "";
                        blockers.add("Unsaved editor: " + owner + editor.getTitle());
                    }
                }
            }
        }
        return blockers;
    }
}
