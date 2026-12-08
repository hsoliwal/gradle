/*
 * SPDX-FileCopyrightText: 2026 Contributors to the Synexia Project (M3)
 * SPDX-License-Identifier: Apache-2.0
 */
package io.synexia.gradle.quality;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

/** Direct original-capture regression; not a simulated Gradle process transport. */
public final class M3BoundedOutputContractMain {
    private static int passes;
    private static int failures;
    private static final byte[] REPORT = ("M3-POLYGLOT-PROVIDERS-V1\n"
            + "provider\tjdk\tcompiler\tjava\n").getBytes(StandardCharsets.UTF_8);

    private M3BoundedOutputContractMain() {}

    public static void main(String[] args) throws Exception {
        var exact = new M3BoundedOutput(REPORT.length, "exact");
        check("empty capture", exact.bytes().length == 0);
        exact.write(REPORT, 0, 5);
        exact.write(REPORT, 5, REPORT.length - 5);
        exact.write(REPORT, 0, 0);
        check("exact limit accepted", Arrays.equals(exact.bytes(), REPORT));
        M3ProviderInventoryV1.validate(new String(exact.bytes(), StandardCharsets.UTF_8));
        check("valid original wire accepted", true);
        byte[] copy = exact.bytes();
        copy[0] = 0;
        check("readout is a defensive copy", Arrays.equals(exact.bytes(), REPORT));
        refused("single-byte overflow rejected", () -> exact.write(1));
        refused("single-byte overflow invalidates old prefix", () ->
                M3ProviderInventoryV1.validate(new String(exact.bytes(), StandardCharsets.UTF_8)));
        refused("zero-length write cannot reset failed capture", () -> exact.write(REPORT, 0, 0));
        refused("repeat readout remains refused", exact::bytes);

        var bulk = new M3BoundedOutput(REPORT.length + 1, "bulk");
        bulk.write(REPORT);
        refused("bulk overflow rejected", () -> bulk.write(new byte[] {1, 2}, 0, 2));
        refused("bulk overflow invalidates valid wire prefix", () ->
                M3ProviderInventoryV1.validate(new String(bulk.bytes(), StandardCharsets.UTF_8)));
        refused("subsequent fitting write cannot restore capture", () -> bulk.write(3));
        refused("bulk readout remains refused", bulk::bytes);

        var malformed = new M3BoundedOutput(3, "range");
        try {
            malformed.write(new byte[3], 2, 2);
            check("invalid range rejected", false);
        } catch (IndexOutOfBoundsException expected) {
            check("invalid range rejected", true);
        }
        malformed.write(new byte[] {1, 2, 3});
        check("invalid range does not corrupt healthy capture", Arrays.equals(malformed.bytes(), new byte[] {1, 2, 3}));

        var concurrent = new M3BoundedOutput(10, "concurrent");
        var ready = new CountDownLatch(2);
        var go = new CountDownLatch(1);
        var admitted = new AtomicInteger();
        var refused = new AtomicInteger();
        var unexpected = new AtomicReference<Throwable>();
        Runnable writer = () -> {
            ready.countDown();
            try {
                if (!go.await(5, TimeUnit.SECONDS)) throw new AssertionError("start timeout");
                concurrent.write(new byte[6]);
                admitted.incrementAndGet();
            } catch (IOException expected) {
                if (expected.getMessage().contains("exceeds output budget")) refused.incrementAndGet();
                else unexpected.set(expected);
            } catch (Throwable failure) {
                unexpected.set(failure);
            }
        };
        Thread first = new Thread(writer, "bounded-output-fixture-1");
        Thread second = new Thread(writer, "bounded-output-fixture-2");
        first.start(); second.start();
        try {
            if (!ready.await(5, TimeUnit.SECONDS)) throw new AssertionError("writers not ready");
        } finally {
            go.countDown();
        }
        first.join(5000); second.join(5000);
        check("writers completed", !first.isAlive() && !second.isAlive() && unexpected.get() == null);
        check("shared budget admits one whole write", admitted.get() == 1 && refused.get() == 1);
        refused("overflow from either writer invalidates capture", concurrent::bytes);
        System.out.println("M3_BOUNDED_OUTPUT_RESULT passes=" + passes + " failures=" + failures);
        if (failures != 0) throw new AssertionError("bounded-output contract failures: " + failures);
    }

    @FunctionalInterface private interface Operation { void run() throws IOException; }

    private static void refused(String label, Operation operation) throws IOException {
        try {
            operation.run();
            check(label, false);
        } catch (IOException expected) {
            check(label, expected.getMessage().contains("exceeds output budget"));
        }
    }

    private static void check(String label, boolean ok) {
        if (ok) passes++; else failures++;
        System.out.println((ok ? "PASS " : "FAIL ") + label);
    }
}
