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

import org.apache.maven.api.services.M3ExternalBuildService;
import org.apache.maven.api.services.M3ExternalBuildWire;

/** Exact Maven #330 source-owner versus Gradle IDE-delta V1 byte compatibility. */
public final class M3IdeDeltaMaven330ParityMain {
    private static int checks;
    private M3IdeDeltaMaven330ParityMain() {}

    public static void main(String[] ignored) throws Exception {
        Random random = new Random(329_330L);
        String[] fragments = {"a", "é", "न", "界", "☕", "🧪", "Z"};
        for (int round = 0; round < 400; round++) {
            List<M3IdeDeltaWire.Change> changes = new ArrayList<>();
            for (int i = 0, count = random.nextInt(35); i < count; i++) {
                StringBuilder path = new StringBuilder("src/")
                        .append(String.format(java.util.Locale.ROOT, "%05d", i));
                for (int n = random.nextInt(6); n > 0; n--) path.append(fragments[random.nextInt(fragments.length)]);
                path.append(".java");
                changes.add(new M3IdeDeltaWire.Change(
                        M3IdeDeltaWire.ChangeKind.values()[random.nextInt(3)], path.toString()));
            }
            var packet = new M3IdeDeltaWire.Packet("gradle", "included::" + round,
                    M3IdeDeltaWire.BuildKind.INCREMENTAL, round % 2 == 0, changes);
            compare(packet);
        }
        List<M3IdeDeltaWire.Change> cap = new ArrayList<>();
        for (int i = 0; i < 65_536; i++) {
            cap.add(new M3IdeDeltaWire.Change(M3IdeDeltaWire.ChangeKind.MODIFIED,
                    "src/p" + String.format(java.util.Locale.ROOT, "%05d", i) + ".java"));
        }
        compare(new M3IdeDeltaWire.Packet("gradle", "cap", M3IdeDeltaWire.BuildKind.AUTO,
                false, cap));
        byte[] valid = M3IdeDeltaWire.encode(new M3IdeDeltaWire.Packet("gradle", "root",
                M3IdeDeltaWire.BuildKind.FULL, false, List.of()));
        refuseBoth(new String(valid, StandardCharsets.UTF_8)
                + "change\tMODIFIED\t../escape\n");
        refuseBoth(new String(valid, StandardCharsets.UTF_8)
                + "change\tBOGUS\tsrc/A.java\n");
        refuseBoth(new String(valid, StandardCharsets.UTF_8)
                + "change\tMODIFIED\tsrc/A.java\textra\n");
        refuseBoth(new String(valid, StandardCharsets.UTF_8) + "\n");
        System.out.println("PASS: " + checks + " exact Maven #330/Gradle canonical byte/row checks");
    }

    private static void compare(M3IdeDeltaWire.Packet packet) throws Exception {
        var maven = new M3ExternalBuildWire.Envelope(packet.provider(), packet.project(),
                packet.kind().name(), packet.complete(), packet.changes().stream()
                        .map(change -> new M3ExternalBuildService.Change(change.path(),
                                M3ExternalBuildService.ChangeKind.valueOf(change.kind().name()), null))
                        .toList());
        byte[] gradleBytes = M3IdeDeltaWire.encode(packet);
        byte[] mavenBytes = M3ExternalBuildWire.encode(maven);
        check(Arrays.equals(gradleBytes, mavenBytes), "canonical Maven/Gradle v1 encoding differs");
        M3ExternalBuildWire.Envelope original = M3ExternalBuildWire.decode(gradleBytes);
        M3IdeDeltaWire.Packet recipient = M3IdeDeltaWire.decode(mavenBytes);
        check(original.equals(maven) && recipient.equals(packet), "Maven/Gradle v1 decoding differs");
    }

    private static void refuseBoth(String wire) throws Exception {
        byte[] bytes = wire.getBytes(StandardCharsets.UTF_8);
        boolean gradle = refused(() -> M3IdeDeltaWire.decode(bytes));
        boolean maven = refused(() -> M3ExternalBuildWire.decode(bytes));
        check(gradle && maven, "invalid packet was admitted by one owner");
    }

    private static boolean refused(Checked check) throws Exception {
        try {
            check.run();
        } catch (IOException | IllegalArgumentException expected) {
            return true;
        }
        return false;
    }

    private static void check(boolean valid, String context) {
        checks++;
        if (!valid) throw new AssertionError(context);
    }

    @FunctionalInterface
    private interface Checked {
        void run() throws Exception;
    }
}
