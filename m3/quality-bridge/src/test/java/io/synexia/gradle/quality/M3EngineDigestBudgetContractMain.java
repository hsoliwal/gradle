/*
 * SPDX-FileCopyrightText: 2026 Contributors to the Synexia Project (M3)
 * SPDX-License-Identifier: Apache-2.0
 */
package io.synexia.gradle.quality;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.RandomAccessFile;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/** Test the original shared digest owner without a Gradle API test double. */
public final class M3EngineDigestBudgetContractMain {
    private static int checks;
    private M3EngineDigestBudgetContractMain() { }

    public static void main(String[] args) throws Exception {
        for (int limit : new int[] {0, 1, 65535, 65536, 65537}) {
            byte[] sample = new byte[limit];
            Arrays.fill(sample, (byte) 42);
            var stream = new Generated(limit);
            var digest = MessageDigest.getInstance("SHA-256");
            M3PolyglotCommands.updateBoundedDigest(stream, digest, limit);
            check(stream.consumed == limit && Arrays.equals(digest.digest(), hash(sample)), "exact boundary " + limit);
            var growing = new Generated(Long.MAX_VALUE);
            refuse(() -> M3PolyglotCommands.updateBoundedDigest(growing, MessageDigest.getInstance("SHA-256"), limit),
                    "byte budget");
            check(growing.consumed == (long) limit + 1, "only one excess byte " + limit);
        }
        byte[] bytes = {0, 1, -1};
        var digest = MessageDigest.getInstance("SHA-256");
        M3PolyglotCommands.updateBoundedDigest(new ByteArrayInputStream(bytes), digest, 64);
        check(Arrays.equals(digest.digest(), hash(bytes)), "early EOF retains hash");
        var zeroRead = new ByteArrayInputStream(bytes) {
            @Override public synchronized int read(byte[] target, int offset, int length) { return 0; }
        };
        digest = MessageDigest.getInstance("SHA-256");
        M3PolyglotCommands.updateBoundedDigest(zeroRead, digest, 3);
        check(Arrays.equals(digest.digest(), hash(bytes)), "zero-read progress");
        try {
            M3PolyglotCommands.updateBoundedDigest(InputStream.nullInputStream(), digest, -1);
            throw new AssertionError("negative bound admitted");
        } catch (IllegalArgumentException expected) { checks++; }
        Path root = Files.createTempDirectory("m3-artifact-digest-");
        try {
            Path jar = root.resolve("fixture.jar");
            Files.write(jar, bytes);
            String expected = HexFormat.of().formatHex(hash(bytes));
            M3PolyglotCommands.verifyEngine(jar, expected); checks++;
            check(M3ProviderClasspath.verify(List.of(jar.toFile()), Map.of("fixture.jar", expected)).equals(List.of(jar.toFile())),
                    "provider uses exact original verifier");
            refuse(() -> M3PolyglotCommands.verifyEngine(jar, "0".repeat(64)), "SHA-256 mismatch");
            refuse(() -> M3ProviderClasspath.verify(List.of(jar.toFile()), Map.of("fixture.jar", "0".repeat(64))), "SHA-256 mismatch");
            refuse(() -> M3PolyglotCommands.verifyEngine(root.resolve("missing.jar"), expected), "bounded");
            Path link = root.resolve("alias.jar");
            Files.createSymbolicLink(link, jar);
            refuse(() -> M3PolyglotCommands.verifyEngine(link, expected), "bounded");
            try (var file = new RandomAccessFile(jar.toFile(), "rw")) { file.setLength(M3PolyglotCommands.MAX_ENGINE_BYTES + 1); }
            refuse(() -> M3PolyglotCommands.verifyEngine(jar, expected), "bounded");
        } finally {
            try (var paths = Files.walk(root)) {
                for (Path path : paths.sorted(Comparator.reverseOrder()).toList()) Files.deleteIfExists(path);
            }
        }
        System.out.println("M3_ENGINE_DIGEST_BUDGET_PASS checks=" + checks);
    }

    private static byte[] hash(byte[] bytes) throws Exception {
        return MessageDigest.getInstance("SHA-256").digest(bytes);
    }

    private static void check(boolean ok, String why) {
        if (!ok) throw new AssertionError(why);
        checks++;
    }

    @FunctionalInterface private interface Read { void run() throws Exception; }

    private static void refuse(Read action, String reason) throws Exception {
        try {
            action.run();
            throw new AssertionError("invalid artifact admitted");
        } catch (IOException expected) { check(expected.getMessage().contains(reason), "refusal: " + expected); }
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
