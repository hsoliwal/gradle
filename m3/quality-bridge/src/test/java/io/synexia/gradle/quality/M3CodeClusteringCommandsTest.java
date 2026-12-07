/*
 * SPDX-FileCopyrightText: 2026 Contributors to the Synexia Project
 * SPDX-License-Identifier: Apache-2.0
 */
package io.synexia.gradle.quality;

import java.io.File;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Exact original CLI grammar, literal options and immutable command plans. */
final class M3CodeClusteringCommandsTest {
    @TempDir Path root;

    @Test
    void preservesLiteralClasspathPropertiesAndClusterArguments() {
        File engine = file("engine with spaces.jar");
        File provider = file("provider.jar");
        String selected = "js=\"/tool path/server\" --literal='$(kept); & value'";
        var options = new M3CodeClusteringCommands.Options(12, 3, 0.5, "", "", selected, 7,
                Map.of("clustering.lsp.jdt.home", "/jdk ls/home", "clustering.lsp.jdt.timeoutSeconds", "20"));
        List<String> argv = M3CodeClusteringCommands.command("java", engine, List.of(provider), "cluster",
                List.of(file("source directory")), file("build/report"), null, null, null, options);
        assertTrue(argv.contains("-Dclustering.lsp.servers=" + selected));
        assertTrue(argv.contains("-Dclustering.lsp.profiles="));
        assertTrue(argv.contains("-Dclustering.lsp.timeoutSeconds=7"));
        assertTrue(argv.contains("-Dclustering.lsp.jdt.home=/jdk ls/home"));
        assertEquals(engine + File.pathSeparator + provider, argv.get(argv.indexOf("-cp") + 1));
        assertEquals(List.of("cluster", file("build/report").toString(), file("source directory").toString()),
                argv.subList(argv.indexOf(M3CodeClusteringCommands.MAIN_CLASS) + 1, argv.size()));
        assertThrows(UnsupportedOperationException.class, () -> argv.add("--changed"));
    }

    @Test
    void omittedGlobalTimeoutPreservesTheOriginalProfileDefaults() {
        var options = new M3CodeClusteringCommands.Options(12, 3, 0.5, "", "jdt", "", null, Map.of());
        List<String> argv = invoke("cluster", List.of(file("src")), null, null, null, options);
        assertTrue(argv.contains("-Dclustering.lsp.profiles=jdt"));
        assertTrue(argv.stream().noneMatch(arg -> arg.startsWith("-Dclustering.lsp.timeoutSeconds=")));
    }

    @Test
    void usesOnlyOriginalJoinAndCompareGrammar() {
        List<String> join = invoke("join", List.of(), file("a.tsv"), file("b.tsv"), null, defaults(""));
        assertEquals(List.of("join", file("a.tsv").toString(), file("b.tsv").toString(), file("build/out").toString()),
                join.subList(join.indexOf(M3CodeClusteringCommands.MAIN_CLASS) + 1, join.size()));
        List<String> compare = invoke("compare", List.of(file("src")), file("a.tsv"), null,
                file("receipts.txt"), defaults("LITERALS_CHANGED"));
        assertTrue(compare.contains("-Dclustering.failOn=LITERALS_CHANGED"));
        assertTrue(compare.contains("-Dclustering.receipts=" + file("receipts.txt")));
        assertEquals(List.of("compare", file("a.tsv").toString(), file("build/out").toString(), file("src").toString()),
                compare.subList(compare.indexOf(M3CodeClusteringCommands.MAIN_CLASS) + 1, compare.size()));
    }

    @Test
    void refusesInventedModesAmbiguousInputsAndUnmodeledJvmOptions() {
        assertThrows(IllegalArgumentException.class,
                () -> invoke("snapshot", List.of(file("src")), null, null, null, defaults("")));
        assertThrows(IllegalArgumentException.class,
                () -> invoke("compare", List.of(file("src")), null, null, null, defaults("")));
        assertThrows(IllegalArgumentException.class,
                () -> invoke("join", List.of(file("src")), file("a"), file("b"), null, defaults("")));
        assertThrows(IllegalArgumentException.class,
                () -> invoke("cluster", List.of(file("src")), file("a"), null, null, defaults("")));
        assertThrows(IllegalArgumentException.class,
                () -> invoke("cluster", List.of(file("src")), null, null, null, defaults("CHANGED")));
        for (String key : List.of("java.class.path", "-javaagent", "clustering.lsp.profiles",
                "clustering.lsp.servers", "clustering.lsp.timeoutSeconds")) {
            assertThrows(IllegalArgumentException.class, () -> options(Map.of(key, "value")));
        }
        assertThrows(IllegalArgumentException.class, () -> options(Map.of("clustering.lsp.jdt.home", "a\nb")));
        assertThrows(IllegalArgumentException.class,
                () -> new M3CodeClusteringCommands.Options(1, 3, Double.NaN, "", "", "", 60, Map.of()));
        assertThrows(IllegalArgumentException.class,
                () -> new M3CodeClusteringCommands.Options(1, 65, 0.5, "", "", "", 60, Map.of()));
        assertThrows(IllegalArgumentException.class,
                () -> new M3CodeClusteringCommands.Options(1, 3, 0.5, "", "", "", 0, Map.of()));
    }

    private List<String> invoke(String mode, List<File> sources, File baseline, File against,
            File receipts, M3CodeClusteringCommands.Options options) {
        return M3CodeClusteringCommands.command("java", file("engine.jar"), List.of(), mode,
                sources, file("build/out"), baseline, against, receipts, options);
    }

    private static M3CodeClusteringCommands.Options defaults(String failOn) {
        return new M3CodeClusteringCommands.Options(12, 3, 0.5, failOn, "", "", null, Map.of());
    }

    private static M3CodeClusteringCommands.Options options(Map<String, String> properties) {
        return new M3CodeClusteringCommands.Options(12, 3, 0.5, "", "", "", 60, properties);
    }

    private File file(String relative) {
        return root.resolve(relative).toFile();
    }
}
