/*
 * SPDX-FileCopyrightText: 2026 Contributors to the Synexia Project (M3)
 * SPDX-License-Identifier: Apache-2.0
 */
package io.synexia.gradle.quality;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Comparator;
import java.util.Objects;

/** Standalone witness for the exact shared byte-snapshot owner, with no Gradle test double. */
public final class M3AnalysisV1SnapshotContractMain {
    private M3AnalysisV1SnapshotContractMain() {}
    private static int checks;

    public static void main(String[] args) throws IOException {
        int limit = 128;
        check(M3AnalysisV1.readBounded(InputStream.nullInputStream(), 0).length == 0, "empty");
        byte[] sample = {0, 1, -1};
        check(Arrays.equals(sample, M3AnalysisV1.readBounded(new ByteArrayInputStream(sample), limit)), "exact bytes");
        check(M3AnalysisV1.sha256(new byte[0]).equals(
                "e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855"), "known digest");
        Generated exact = new Generated(limit);
        check(M3AnalysisV1.readBounded(exact, limit).length == limit && exact.consumed == limit, "exact limit");
        Generated excessive = new Generated(Long.MAX_VALUE);
        refuse(() -> M3AnalysisV1.readBounded(excessive, limit), "grew beyond the byte budget");
        check(excessive.consumed == limit + 1, "one excess byte only");
        try {
            M3AnalysisV1.readBounded(InputStream.nullInputStream(), Integer.MAX_VALUE);
            throw new AssertionError("overflowing byte budget accepted");
        } catch (IllegalArgumentException expected) {
            checks++;
        }
        Path root = Files.createTempDirectory("m3-analysis-snapshot-");
        try {
            Path file = root.resolve("report.tsv");
            byte[] accepted = report("INFO");
            byte[] replacement = report("ERROR");
            Files.write(file, accepted);
            byte[] snapshot = M3AnalysisV1.readBounded(file, M3AnalysisV1.MAX_BYTES);
            String digest = M3AnalysisV1.sha256(snapshot);
            Files.write(file, replacement);
            check(!M3AnalysisV1.sha256(M3AnalysisV1.readBounded(file, M3AnalysisV1.MAX_BYTES)).equals(digest),
                    "changed file no longer has accepted digest");
            check(M3AnalysisV1.sha256(snapshot).equals(digest), "local byte snapshot unchanged");
            var parsed = M3AnalysisV1.parse(snapshot);
            check(parsed.size() == 1 && parsed.errors() == 0 && parsed.entry(0).severity() == M3AnalysisV1.Severity.INFO,
                    "parse exactly the verified original bytes after file replacement");
            check(M3AnalysisV1.parse(M3AnalysisV1.readBounded(file, M3AnalysisV1.MAX_BYTES)).errors() == 1,
                    "the replacement is materially different, not an inert fixture");
            Files.write(file, new byte[limit]);
            check(M3AnalysisV1.readBounded(file, limit).length == limit, "exact file budget");
            Files.write(file, new byte[limit + 1]);
            refuse(() -> M3AnalysisV1.readBounded(file, limit), "bounded, regular non-symlink file");
            refuse(() -> M3AnalysisV1.readBounded(root.resolve("missing"), limit), "bounded, regular non-symlink file");
            refuse(() -> M3AnalysisV1.readBounded(root, limit), "bounded, regular non-symlink file");
            Path link = root.resolve("link");
            Files.createSymbolicLink(link, file);
            refuse(() -> M3AnalysisV1.readBounded(link, limit + 1), "bounded, regular non-symlink file");
        } finally {
            try (var paths = Files.walk(root)) {
                for (Path path : paths.sorted(Comparator.reverseOrder()).toList()) Files.deleteIfExists(path);
            }
        }
        System.out.println("M3_ANALYSIS_VERIFIED_SNAPSHOT_PASS checks=" + checks);
    }

    private static byte[] report(String severity) {
        return ("M3-STATIC-ANALYSIS-V1\nstatus\tPARTIAL\nrule\tseverity\tpath\tline\tcolumn\tmessage64\n"
                + "Rule\t" + severity + "\tsrc/A.java\t1\t1\tbWVzc2FnZQ\n").getBytes(StandardCharsets.UTF_8);
    }

    @FunctionalInterface
    private interface Read { byte[] run() throws IOException; }

    private static void refuse(Read read, String diagnostic) throws IOException {
        try {
            read.run();
            throw new AssertionError("invalid snapshot accepted");
        } catch (IOException expected) {
            check(expected.getMessage().contains(diagnostic), "specific refusal: " + diagnostic);
        }
    }

    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
        checks++;
    }

    private static final class Generated extends InputStream {
        private final long length;
        private long consumed;
        Generated(long length) { this.length = length; }
        @Override public int read() { if (consumed == length) return -1; consumed++; return 42; }
        @Override public int read(byte[] target, int offset, int count) {
            Objects.checkFromIndexSize(offset, count, target.length);
            if (count == 0) return 0;
            if (consumed == length) return -1;
            int n = (int) Math.min(count, length - consumed);
            Arrays.fill(target, offset, offset + n, (byte) 42);
            consumed += n;
            return n;
        }
    }
}
