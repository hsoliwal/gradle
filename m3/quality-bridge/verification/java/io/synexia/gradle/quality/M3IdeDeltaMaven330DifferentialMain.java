/*
 * SPDX-FileCopyrightText: 2026 Contributors to the Synexia Project
 * SPDX-License-Identifier: Apache-2.0
 */
package io.synexia.gradle.quality;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Random;

import org.apache.maven.api.services.M3ExternalBuildWire;

/** Exact merged Maven #330 vs Gradle native V1 wire differential, no Maven goal or cache reuse. */
public final class M3IdeDeltaMaven330DifferentialMain {
    private static final Random RANDOM = new Random(33032920261130L);
    private static final String[] TOKENS = {"a", "b", "é", "न", "界", "🧪", "_", ".", "-"};
    private static int checked;
    private static int accepted;
    private static int rejected;

    private M3IdeDeltaMaven330DifferentialMain() {}

    private static void compare(byte[] input) throws IOException {
        M3ExternalBuildWire.Envelope maven = null;
        M3IdeDeltaWire.Packet gradle = null;
        boolean mavenAccepted = false;
        boolean gradleAccepted = false;
        try {
            maven = M3ExternalBuildWire.decode(input);
            mavenAccepted = true;
        } catch (IOException | IllegalArgumentException refused) {
            // A malformed source-owner packet is expected in the negative corpus.
        }
        try {
            gradle = M3IdeDeltaWire.decode(input);
            gradleAccepted = true;
        } catch (IOException | IllegalArgumentException refused) {
            // The same original v1 packet must be rejected by both owners.
        }
        if (mavenAccepted != gradleAccepted) {
            throw new AssertionError("Maven/Gradle admission mismatch at sample " + checked);
        }
        if (mavenAccepted) {
            accepted++;
            if (!maven.providerId().equals(gradle.provider())
                    || !maven.projectId().equals(gradle.project())
                    || !maven.buildKind().equals(gradle.kind().name())
                    || maven.deltaComplete() != gradle.complete()
                    || maven.changes().size() != gradle.changes().size()) {
                throw new AssertionError("Maven/Gradle v1 header changed at sample " + checked);
            }
            for (int i = 0; i < maven.changes().size(); i++) {
                var original = maven.changes().get(i);
                var received = gradle.changes().get(i);
                if (!original.relativePath().equals(received.path())
                        || !original.kind().name().equals(received.kind().name())) {
                    throw new AssertionError("Maven/Gradle source change changed at sample " + checked);
                }
            }
            if (!Arrays.equals(input, M3ExternalBuildWire.encode(maven))
                    || !Arrays.equals(input, M3IdeDeltaWire.encode(gradle))) {
                throw new AssertionError("Maven/Gradle canonical bytes changed at sample " + checked);
            }
        } else {
            rejected++;
        }
        checked++;
    }

    private static String path(int index) {
        StringBuilder name = new StringBuilder("src/");
        name.append(String.format(java.util.Locale.ROOT, "%05d", index));
        for (int n = RANDOM.nextInt(11); n > 0; n--) {
            name.append(TOKENS[RANDOM.nextInt(TOKENS.length)]);
        }
        return name.append(".java").toString();
    }

    public static void main(String[] ignored) throws Exception {
        for (int round = 0; round < 20_000; round++) {
            List<M3IdeDeltaWire.Change> changes = new ArrayList<>();
            int rows = RANDOM.nextInt(60);
            for (int i = 0; i < rows; i++) {
                changes.add(new M3IdeDeltaWire.Change(
                        M3IdeDeltaWire.ChangeKind.values()[RANDOM.nextInt(3)], path(i)));
            }
            var packet = new M3IdeDeltaWire.Packet("gradle", "root::" + round,
                    M3IdeDeltaWire.BuildKind.values()[RANDOM.nextInt(4)], false, changes);
            byte[] canonical = M3IdeDeltaWire.encode(packet);
            compare(canonical);
            String text = new String(canonical, StandardCharsets.UTF_8);
            switch (RANDOM.nextInt(27)) {
                case 0 -> text = text.replace("\n", "\r\n");
                case 1 -> text = "\ufeff" + text;
                case 2 -> text = text.replace("change\t", "CHANGE\t");
                case 3 -> text = text.replace("kind\t", "kind\tBAD\t");
                case 4 -> text = text.replace("complete\tfalse", "complete\tTRUE");
                case 5 -> text = text.replace("project64\t", "project64\t=");
                case 6 -> text = text + "change\tADDED\t../bad.java\n";
                case 7 -> text = text + "change\tBOGUS\tsrc/z.java\n";
                case 8 -> text = text + "change\tADDED\t/a.java\n";
                case 9 -> text = text + "change\tADDED\tsrc/a\textra\n";
                case 10 -> text = text + "change\tADDED\tsrc/a\tsrc/z\n";
                case 11 -> text = text + "change\tADDED\tsrc/Z\nchange\tDELETED\tsrc/A\n";
                case 12 -> text = text + "\n";
                case 13 -> text = text.substring(0, text.length() - 1);
                case 14 -> text = text.replace("provider\tgradle", "provider\tgradle ");
                case 15 -> text = text.replace("provider\tgradle", "provider\t ");
                case 16 -> text = text.replace("provider\tgradle", "provider\t" + "z".repeat(4096));
                case 17 -> text = text.replace("project64\t", "project64\t" + "a".repeat(4096));
                case 18 -> text = text.replace("kind\t", "kind\t" + "z".repeat(4096));
                case 19 -> text = text.replace("kind\t", "KIND\t");
                case 20 -> text = text.replace("M3-IDE-DELTA-V1", "M3-IDE-DELTA-V3");
                case 21 -> text = text.replace("M3-IDE-DELTA-V1", "M3-IDE-DELTA-V1\t");
                case 22 -> text = text.replace("kind\t", "kind\t\t");
                case 23 -> text = text.replace("change\t", "change\t\t");
                case 24 -> text = text.replace("change\t", "change\tDELETED\t");
                case 25 -> text = text.replace("src/", "src//");
                default -> {
                    // Positive control. Both formats must remain byte-identical.
                }
            }
            compare(text.getBytes(StandardCharsets.UTF_8));
        }
        if (checked != 40_000 || accepted < 10_000 || rejected < 10_000) {
            throw new AssertionError("incomplete seeded source-owner coverage");
        }
        System.out.println("PASS: " + checked + " exact Maven #330/Gradle packet comparisons ("
                + accepted + " admitted, " + rejected + " refused)");
    }
}
