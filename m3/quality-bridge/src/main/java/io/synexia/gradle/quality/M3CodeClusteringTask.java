/*
 * SPDX-FileCopyrightText: 2026 Contributors to the Synexia Project
 * SPDX-License-Identifier: Apache-2.0
 */
package io.synexia.gradle.quality;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.List;

import javax.inject.Inject;

import org.gradle.api.DefaultTask;
import org.gradle.api.GradleException;
import org.gradle.api.file.ConfigurableFileCollection;
import org.gradle.api.file.DirectoryProperty;
import org.gradle.api.file.ProjectLayout;
import org.gradle.api.file.RegularFileProperty;
import org.gradle.api.provider.MapProperty;
import org.gradle.api.provider.Property;
import org.gradle.api.tasks.Input;
import org.gradle.api.tasks.InputFile;
import org.gradle.api.tasks.InputFiles;
import org.gradle.api.tasks.Internal;
import org.gradle.api.tasks.Optional;
import org.gradle.api.tasks.OutputDirectory;
import org.gradle.api.tasks.PathSensitive;
import org.gradle.api.tasks.PathSensitivity;
import org.gradle.api.tasks.TaskAction;
import org.gradle.api.tasks.UntrackedTask;
import org.gradle.process.ExecOperations;

/** Opt-in delegation to the original Maven clustering CLI; reports never authorize source edits. */
@UntrackedTask(because = "Original source providers and external language servers do not prove build-cache eligibility")
public abstract class M3CodeClusteringTask extends DefaultTask {
    @Input public abstract Property<String> getJavaExecutable();
    @InputFile @PathSensitive(PathSensitivity.NONE)
    public abstract RegularFileProperty getEngineJar();
    @Input public abstract Property<String> getEngineSha256();
    @InputFiles @PathSensitive(PathSensitivity.NONE)
    public abstract ConfigurableFileCollection getProviderJars();
    @Input public abstract MapProperty<String, String> getProviderJarSha256();
    @Internal public abstract DirectoryProperty getWorkspace();
    @InputFiles @PathSensitive(PathSensitivity.RELATIVE)
    public abstract ConfigurableFileCollection getSourceDirectories();
    @OutputDirectory public abstract DirectoryProperty getOutputDirectory();
    @Input public abstract Property<String> getMode();
    @Optional @InputFile @PathSensitive(PathSensitivity.NONE)
    public abstract RegularFileProperty getBaseline();
    @Optional @InputFile @PathSensitive(PathSensitivity.NONE)
    public abstract RegularFileProperty getAgainst();
    @Optional @InputFile @PathSensitive(PathSensitivity.NONE)
    public abstract RegularFileProperty getReceipts();
    @Input public abstract Property<String> getFailOn();
    @Input public abstract Property<Integer> getMinTokens();
    @Input public abstract Property<Integer> getRadius();
    @Input public abstract Property<Double> getFileThreshold();
    @Input public abstract Property<String> getLspProfiles();
    @Input public abstract Property<String> getLspServers();
    @Optional @Input public abstract Property<Integer> getLspTimeoutSeconds();
    @Input public abstract MapProperty<String, String> getLspProperties();

    @Inject protected abstract ExecOperations getExecOperations();
    @Inject protected abstract ProjectLayout getProjectLayout();

    /** Revalidates every original JAR and admitted path before each process invocation. */
    @TaskAction
    public void runClustering() {
        Path root = absolute(getWorkspace().get().getAsFile());
        Path build = absolute(getProjectLayout().getBuildDirectory().get().getAsFile());
        Path output = absolute(getOutputDirectory().get().getAsFile());
        Path engine = absolute(getEngineJar().get().getAsFile());
        String mode = getMode().get();
        List<File> sources = mode.equals("join") ? List.of() : getSourceDirectories().getFiles().stream()
                .map(file -> absolute(file).toFile()).sorted(Comparator.comparing(File::getPath)).toList();
        File baseline = optional(getBaseline());
        File against = optional(getAgainst());
        File receipts = optional(getReceipts());
        try {
            requirePaths(root, build, output, sources, baseline, against, receipts, mode);
            M3PolyglotCommands.verifyEngine(engine, getEngineSha256().get());
            List<File> providers = M3ProviderClasspath.verify(
                    getProviderJars().getFiles(), getProviderJarSha256().get());
            var options = new M3CodeClusteringCommands.Options(getMinTokens().get(), getRadius().get(),
                    getFileThreshold().get(), getFailOn().get(), getLspProfiles().get(), getLspServers().get(),
                    getLspTimeoutSeconds().getOrNull(), getLspProperties().get());
            List<String> command = M3CodeClusteringCommands.command(getJavaExecutable().get(), engine.toFile(),
                    providers, mode, sources, output.toFile(), baseline, against, receipts, options);
            getExecOperations().exec(spec -> {
                spec.setExecutable(command.get(0));
                spec.setArgs(command.subList(1, command.size()));
                spec.setWorkingDir(root.toFile());
                // Empty original properties otherwise fall back to these environment selections.
                spec.environment("CLUSTERING_LSP_PROFILES", "");
                spec.environment("CLUSTERING_LSP_SERVERS", "");
                spec.environment("CLUSTERING_LSP_TIMEOUT_SECONDS", "");
            });
        } catch (IOException refused) {
            throw new GradleException("Original Maven clustering artifacts or paths refused", refused);
        }
    }

    private static File optional(RegularFileProperty file) {
        return file.isPresent() ? absolute(file.get().getAsFile()).toFile() : null;
    }

    private static Path absolute(File file) {
        return file.toPath().toAbsolutePath().normalize();
    }

    private static void requirePaths(Path root, Path build, Path output, List<File> sources,
            File baseline, File against, File receipts, String mode) throws IOException {
        if (!Files.isDirectory(root, LinkOption.NOFOLLOW_LINKS) || !build.startsWith(root)
                || build.equals(root) || !output.startsWith(build) || output.equals(build)) {
            throw new IOException("clustering output requires a project-local build subdirectory");
        }
        rejectLinks(root, root);
        rejectLinks(root, output);
        for (File source : sources) {
            Path path = absolute(source);
            if (!path.startsWith(root) || !Files.isDirectory(path, LinkOption.NOFOLLOW_LINKS)
                    || path.startsWith(output) || output.startsWith(path)) {
                throw new IOException("clustering source and output scopes must be disjoint project directories");
            }
            rejectLinks(root, path);
        }
        for (File input : new File[] {baseline, against, receipts}) {
            if (input == null) continue;
            Path path = absolute(input);
            if (!path.startsWith(root) || path.startsWith(output)
                    || !Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS)) {
                throw new IOException("clustering tables and receipts require existing project-local input files");
            }
            rejectLinks(root, path);
        }
        List<String> reports = switch (mode) {
            case "cluster" -> List.of("ATOM_HASHES.tsv", "CLUSTERS.tsv", "PLANE_SUMMARY.tsv",
                    "FILE_PAIRS.tsv", "FILE_CLUSTERS.tsv");
            case "join" -> List.of("JOIN.tsv", "COVERAGE.tsv");
            case "compare" -> List.of("COMPARE.tsv");
            default -> throw new IOException("unknown original Maven clustering mode");
        };
        for (String report : reports) {
            Path path = output.resolve(report);
            if (Files.exists(path, LinkOption.NOFOLLOW_LINKS)
                    && !Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS)) {
                throw new IOException("clustering output cannot replace a linked or nonregular report");
            }
        }
    }

    private static void rejectLinks(Path root, Path path) throws IOException {
        for (Path current = path; current != null && current.startsWith(root); current = current.getParent()) {
            if (Files.isSymbolicLink(current)) throw new IOException("linked clustering admission path");
        }
    }
}
