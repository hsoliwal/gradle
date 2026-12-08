/*
 * SPDX-FileCopyrightText: 2026 Contributors to the Synexia Project
 * SPDX-License-Identifier: Apache-2.0
 */
package io.synexia.gradle.quality;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.util.Objects;

/** Bounded byte capture shared by Maven-backed Gradle proxy tasks. */
final class M3BoundedOutput extends OutputStream {
    private final int limit;
    private final String label;
    private final ByteArrayOutputStream data = new ByteArrayOutputStream();
    private boolean overflowed;

    M3BoundedOutput(int limit, String label) {
        if (limit <= 0) throw new IllegalArgumentException("invalid output budget");
        this.limit = limit;
        this.label = label;
    }

    @Override
    public synchronized void write(int next) throws IOException {
        admit(1);
        data.write(next);
    }

    @Override
    public synchronized void write(byte[] source, int offset, int length) throws IOException {
        Objects.checkFromIndexSize(offset, length, source.length);
        admit(length);
        data.write(source, offset, length);
    }

    /** Once an overflow is observed, no previously captured prefix can be published. */
    private void admit(int length) throws IOException {
        if (overflowed || length > limit - data.size()) {
            overflowed = true;
            throw new IOException(label + " exceeds output budget");
        }
    }

    /** Even if an output pump catches a write failure, the report remains invalid. */
    synchronized byte[] bytes() throws IOException {
        admit(0);
        return data.toByteArray();
    }
}
