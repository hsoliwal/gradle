/*
 * SPDX-FileCopyrightText: 2026 Contributors to the Synexia Project
 * SPDX-License-Identifier: Apache-2.0
 */
package io.synexia.gradle.quality;

import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.regex.Pattern;

/** Controlled protocol fixture; the tested client is the original Maven LSP4J provider. */
public final class M3ClusteringProtocolServer {
    private static final Pattern ID = Pattern.compile("\"id\"\\s*:\\s*(\"[A-Za-z0-9_-]+\"|\\d+)");

    private M3ClusteringProtocolServer() {}

    public static void main(String[] args) throws IOException {
        Path marker = Path.of(args[0]);
        try (BufferedInputStream input = new BufferedInputStream(System.in)) {
            String message;
            while ((message = read(input)) != null) {
                var id = ID.matcher(message);
                if (message.contains("\"initialize\"") && id.find()) {
                    mark(marker, "initialize");
                    reply(id.group(1), "{\"capabilities\":{\"documentSymbolProvider\":true}}");
                } else if (message.contains("\"textDocument/documentSymbol\"") && id.find()) {
                    mark(marker, "symbols");
                    reply(id.group(1), "[{\"name\":\"serverChosen\",\"kind\":12,"
                            + "\"range\":{\"start\":{\"line\":0,\"character\":0},\"end\":{\"line\":4,\"character\":1}},"
                            + "\"selectionRange\":{\"start\":{\"line\":0,\"character\":9},"
                            + "\"end\":{\"line\":0,\"character\":16}}}]");
                } else if (message.contains("\"shutdown\"") && id.find()) {
                    reply(id.group(1), "null");
                } else if (message.contains("\"exit\"")) {
                    return;
                }
            }
        }
    }

    private static String read(BufferedInputStream input) throws IOException {
        ByteArrayOutputStream header = new ByteArrayOutputStream();
        int last = 0;
        while (last != 0x0d0a0d0a) {
            int next = input.read();
            if (next < 0) return null;
            header.write(next);
            if (header.size() > 8192) throw new IOException("fixture header exceeds bound");
            last = (last << 8) | next;
        }
        int length = -1;
        for (String line : header.toString(StandardCharsets.US_ASCII).split("\r\n")) {
            if (line.startsWith("Content-Length:")) length = Integer.parseInt(line.substring(15).strip());
        }
        if (length < 0 || length > 1024 * 1024) throw new IOException("fixture message exceeds bound");
        byte[] bytes = input.readNBytes(length);
        if (bytes.length != length) throw new IOException("truncated fixture message");
        return new String(bytes, StandardCharsets.UTF_8);
    }

    private static void reply(String id, String result) throws IOException {
        byte[] body = ("{\"jsonrpc\":\"2.0\",\"id\":" + id + ",\"result\":" + result + "}")
                .getBytes(StandardCharsets.UTF_8);
        System.out.write(("Content-Length: " + body.length + "\r\n\r\n").getBytes(StandardCharsets.US_ASCII));
        System.out.write(body);
        System.out.flush();
    }

    private static void mark(Path marker, String event) throws IOException {
        Files.writeString(marker, event + "\n", StandardCharsets.UTF_8,
                StandardOpenOption.CREATE, StandardOpenOption.APPEND);
    }
}
