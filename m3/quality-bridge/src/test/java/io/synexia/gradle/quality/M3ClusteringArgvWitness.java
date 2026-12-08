/*
 * SPDX-FileCopyrightText: 2026 Contributors to the Synexia Project (M3)
 * SPDX-License-Identifier: Apache-2.0
 */
package io.synexia.gradle.quality;

import java.io.File;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.TimeUnit;

/** Standalone witness of the original receiver's pin and argv owners, not a Gradle task simulation. */
public final class M3ClusteringArgvWitness {
    private M3ClusteringArgvWitness() { }

    public static void main(String[] args) throws Exception {
        if (args.length < 9 || (args.length - 7) % 2 != 0) throw new IllegalArgumentException("missing exact inputs");
        String java = args[0];
        File engine = new File(args[1]);
        M3PolyglotCommands.verifyEngine(engine.toPath(), args[2]);
        Path root = Path.of(args[3]);
        File output = new File(args[4]);
        String profile = args[5];
        String command = args[6];
        List<File> providers = new ArrayList<>();
        Map<String, String> pins = new TreeMap<>();
        for (int i = 7; i < args.length; i += 2) {
            File provider = new File(args[i]);
            providers.add(provider);
            if (pins.put(provider.getName(), args[i + 1]) != null) throw new IllegalArgumentException("duplicate provider");
        }
        var admitted = M3ProviderClasspath.verify(providers, pins);
        var options = new M3CodeClusteringCommands.Options(12, 3, 0.5, "", profile, "", 20,
                profile.isEmpty() ? Map.of() : Map.of("clustering.lsp.cdt.command", command));
        List<String> argv = M3CodeClusteringCommands.command(java, engine, admitted, "cluster",
                List.of(root.resolve("src").toFile()), output, null, null, null, options);
        ProcessBuilder processBuilder = new ProcessBuilder(argv).directory(root.toFile()).inheritIO();
        for (String key : List.of("CLUSTERING_LSP_PROFILES", "CLUSTERING_LSP_SERVERS", "CLUSTERING_LSP_TIMEOUT_SECONDS")) {
            processBuilder.environment().put(key, "");
        }
        Process process = processBuilder.start();
        try {
            if (!process.waitFor(90, TimeUnit.SECONDS)) throw new IllegalStateException("original CLI exceeded deadline");
            if (process.exitValue() != 0) throw new IllegalStateException("original CLI exit " + process.exitValue());
        } finally {
            if (process.isAlive()) {
                process.destroyForcibly();
                process.waitFor(5, TimeUnit.SECONDS);
            }
        }
        System.out.println("M3_CLUSTERING_EXACT_ARGV_WITNESS_PASS");
    }
}
