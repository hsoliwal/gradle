/*
 * SPDX-FileCopyrightText: 2026 Contributors to the Synexia Project
 * SPDX-License-Identifier: Apache-2.0
 */
package io.synexia.gradle.quality;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.AbstractList;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Random;

/** Java 17, dependency-free Maven #329 bounded IDE-wire consumer contract. */
public final class M3IdeDeltaBoundsContractMain {
    private static int checks;
    private M3IdeDeltaBoundsContractMain() {}

    public static void main(String[] ignored) throws Exception {
        var sample = new M3IdeDeltaWire.Packet("gradle", "root::child",
                M3IdeDeltaWire.BuildKind.INCREMENTAL, false,
                List.of(new M3IdeDeltaWire.Change(M3IdeDeltaWire.ChangeKind.ADDED, "src/é/नमूना.java")));
        byte[] original = M3IdeDeltaWire.encode(sample);
        require(Arrays.equals(original, M3IdeDeltaWire.encode(M3IdeDeltaWire.decode(original))),
                "canonical multilingual wire remains byte-identical");

        List<M3IdeDeltaWire.Change> maximal = new ArrayList<>();
        for (int i = 0; i < 65_536; i++) {
            maximal.add(new M3IdeDeltaWire.Change(M3IdeDeltaWire.ChangeKind.MODIFIED,
                    "src/p" + String.format(java.util.Locale.ROOT, "%05d", i) + ".java"));
        }
        var max = new M3IdeDeltaWire.Packet("gradle", "root::child",
                M3IdeDeltaWire.BuildKind.AUTO, false, maximal);
        byte[] maxWire = M3IdeDeltaWire.encode(max);
        require(M3IdeDeltaWire.decode(maxWire).equals(max), "exactly 65,536 rows remain valid");
        String extra = new String(maxWire, StandardCharsets.UTF_8) + "change\tMODIFIED\tsrc/p65536.java\n";
        refuse(() -> M3IdeDeltaWire.decode(extra.getBytes(StandardCharsets.UTF_8)),
                "65,537th row must refuse before constructing another change");
        maximal.add(new M3IdeDeltaWire.Change(M3IdeDeltaWire.ChangeKind.MODIFIED, "src/p65536.java"));
        refuse(() -> new M3IdeDeltaWire.Packet("gradle", "root::child",
                M3IdeDeltaWire.BuildKind.AUTO, false, maximal), "oversized change collection");

        List<M3IdeDeltaWire.Change> untrusted = new AbstractList<>() {
            @Override public int size() { return 65_537; }
            @Override public M3IdeDeltaWire.Change get(int index) {
                throw new AssertionError("over-budget list content must not be traversed");
            }
            @Override public Object[] toArray() {
                throw new AssertionError("over-budget list must not be copied");
            }
        };
        refuse(() -> new M3IdeDeltaWire.Packet("gradle", "root::child",
                M3IdeDeltaWire.BuildKind.AUTO, false, untrusted), "pre-copy reported-size refusal");

        M3IdeDeltaWire.Change first = new M3IdeDeltaWire.Change(
                M3IdeDeltaWire.ChangeKind.ADDED, "src/A.java");
        List<M3IdeDeltaWire.Change> inconsistent = new AbstractList<>() {
            @Override public int size() { return 1; }
            @Override public M3IdeDeltaWire.Change get(int index) {
                if (index == 0) return first;
                throw new IndexOutOfBoundsException(index);
            }
            @Override public Object[] toArray() {
                Object[] actual = new Object[65_537];
                Arrays.fill(actual, first);
                return actual;
            }
        };
        refuse(() -> new M3IdeDeltaWire.Packet("gradle", "root::child",
                M3IdeDeltaWire.BuildKind.AUTO, false, inconsistent), "post-copy inconsistent-list refusal");

        String header = "M3-IDE-DELTA-V1\nprovider\t" + "x".repeat(4_097)
                + "\nproject64\tcm9vdA\nkind\tAUTO\ncomplete\tfalse\n";
        refuse(() -> M3IdeDeltaWire.decode(header.getBytes(StandardCharsets.UTF_8)),
                "oversized header is rejected before field allocation");
        String base = "M3-IDE-DELTA-V1\nprovider\tgradle\nproject64\tcm9vdA\nkind\tAUTO\ncomplete\tfalse\n";
        refuse(() -> M3IdeDeltaWire.decode((base + "change\tADDED\t" + "a".repeat(4_097)
                + "\n").getBytes(StandardCharsets.UTF_8)), "oversized row");
        refuse(() -> M3IdeDeltaWire.decode((base + "change\tADDED\tfoo\textra\n")
                .getBytes(StandardCharsets.UTF_8)), "extra tab-delimited column");
        refuse(() -> M3IdeDeltaWire.decode((base + "change\tADDED\tsrc/z\n"
                + "change\tADDED\tsrc/a\n").getBytes(StandardCharsets.UTF_8)), "unsorted paths");
        refuse(() -> M3IdeDeltaWire.decode((base + "change\tADDED\tsrc/a\n"
                + "change\tADDED\tsrc/a\n").getBytes(StandardCharsets.UTF_8)), "duplicate paths");
        refuse(() -> M3IdeDeltaWire.decode((base + "\n".repeat(150_000))
                .getBytes(StandardCharsets.UTF_8)), "many tiny rows under 8 MiB must refuse");
        refuse(() -> M3IdeDeltaWire.decode((base + "change\tADDED\tsrc/abc")
                .getBytes(StandardCharsets.UTF_8)), "missing final LF");

        String wide = "x".repeat(180);
        List<M3IdeDeltaWire.Change> heavy = new ArrayList<>();
        for (int i = 0; i < 55_000; i++) {
            heavy.add(new M3IdeDeltaWire.Change(M3IdeDeltaWire.ChangeKind.MODIFIED,
                    "src/x" + String.format(java.util.Locale.ROOT, "%05d", i) + wide));
        }
        var heavyPacket = new M3IdeDeltaWire.Packet("gradle", "root",
                M3IdeDeltaWire.BuildKind.INCREMENTAL, false, heavy);
        refuse(() -> M3IdeDeltaWire.encode(heavyPacket), "encoder pre-admission 8 MiB bound");

        Random random = new Random(329_330L);
        String[] parts = {"a", "é", "न", "界", "☕", "🧪", "Z"};
        for (int round = 0; round < 300; round++) {
            List<M3IdeDeltaWire.Change> changes = new ArrayList<>();
            int count = random.nextInt(27);
            for (int i = 0; i < count; i++) {
                StringBuilder name = new StringBuilder("src/");
                name.append(String.format(java.util.Locale.ROOT, "%03d", i));
                for (int n = random.nextInt(6); n > 0; n--) {
                    name.append(parts[random.nextInt(parts.length)]);
                }
                name.append(".java");
                changes.add(new M3IdeDeltaWire.Change(M3IdeDeltaWire.ChangeKind.values()[random.nextInt(3)],
                        name.toString()));
            }
            var packet = new M3IdeDeltaWire.Packet("gradle", "root::" + round,
                    M3IdeDeltaWire.BuildKind.INCREMENTAL, round % 2 == 0, changes);
            byte[] roundtrip = M3IdeDeltaWire.encode(packet);
            require(M3IdeDeltaWire.decode(roundtrip).equals(packet), "seeded Unicode round trip " + round);
            require(Arrays.equals(roundtrip, M3IdeDeltaWire.encode(M3IdeDeltaWire.decode(roundtrip))),
                    "seeded canonical byte identity " + round);
        }
        System.out.println("PASS: " + checks + " bounded IDE delta checks; unchanged Maven v1 bytes");
    }

    private static void require(boolean ok, String name) {
        checks++;
        if (!ok) throw new AssertionError(name);
    }

    private static void refuse(Checked operation, String name) throws Exception {
        checks++;
        try {
            operation.run();
        } catch (IOException | IllegalArgumentException accepted) {
            return;
        }
        throw new AssertionError("accepted invalid M3 IDE delta: " + name);
    }

    @FunctionalInterface
    private interface Checked {
        void run() throws Exception;
    }
}
