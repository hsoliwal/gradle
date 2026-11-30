#!/bin/sh
# SPDX-License-Identifier: Apache-2.0
# Exact original Gradle argv owner; isolated helper stubs do not qualify a Gradle distribution.
set -eu
HERE=$(CDPATH= cd -- "$(dirname -- "$0")/.." && pwd)
SOURCE=${M3_OPERATOR_COMMANDS_SOURCE:-"$HERE/src/main/java/io/synexia/gradle/quality/M3SmartReviewCommands.java"}
EXPECTED='96b5effbe3e3be3426f04f59e9e82c17b87f3ed2'
[ -f "$SOURCE" ] && [ ! -L "$SOURCE" ] || { echo 'REFUSED_NONREGULAR_OPERATOR_COMMANDS_SOURCE' >&2; exit 1; }
[ "$(git hash-object "$SOURCE")" = "$EXPECTED" ] || { echo 'REFUSED_OPERATOR_COMMANDS_SOURCE_DRIFT' >&2; exit 1; }
WORK=$(mktemp -d)
trap 'rm -rf "$WORK"' EXIT HUP INT TERM
PKG="$WORK/src/io/synexia/gradle/quality"
mkdir -p "$PKG" "$WORK/classes"
cat > "$PKG/M3QualityCommands.java" <<'JAVA'
package io.synexia.gradle.quality;
final class M3QualityCommands {
    private M3QualityCommands() {}
    static String executable(String raw) {
        if (raw == null || raw.isBlank() || !raw.equals(raw.trim())
                || raw.chars().anyMatch(Character::isISOControl)) {
            throw new IllegalArgumentException("invalid Java executable");
        }
        return raw;
    }
}
JAVA
cat > "$PKG/M3PolyglotCommands.java" <<'JAVA'
package io.synexia.gradle.quality;
import java.io.File;
import java.util.List;
final class M3PolyglotCommands {
    private M3PolyglotCommands() {}
    static String classpath(File engine, List<File> providers) {
        return engine.getAbsolutePath();
    }
}
JAVA
cat > "$PKG/M3OperatorArgsContractMain.java" <<'JAVA'
package io.synexia.gradle.quality;
import java.io.File;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

public final class M3OperatorArgsContractMain {
    private static int assertions;
    private M3OperatorArgsContractMain() {}
    public static void main(String[] args) {
        Map<String,String> a = base();
        a.put("--operator-catalog", "approved-operators.tsv");
        refused(() -> command(M3SmartReviewCommands.CODE_AGENT_MAIN, a), "catalog without source-bound machine ledger");
        a.put("--machine-evidence", "machine.tsv");
        List<String> selected = command(M3SmartReviewCommands.CODE_AGENT_MAIN, a);
        ok(selected.contains("--operator-catalog"), "selected original Maven catalog option");
        ok(selected.contains("--machine-evidence"), "selected original Maven machine evidence option");
        ok("approved-operators.tsv".equals(selected.get(selected.indexOf("--operator-catalog")+1)), "literal operator path");
        ok("machine.tsv".equals(selected.get(selected.indexOf("--machine-evidence")+1)), "literal machine path");
        ok(selected.equals(command(M3SmartReviewCommands.CODE_AGENT_MAIN, new TreeMap<>(a))), "deterministic argv sort");
        ok("java".equals(selected.get(0)), "direct Java entry");
        ok(!selected.contains("sh") && !selected.contains("bash"), "no shell");
        refused(() -> selected.add("shell"), "immutable command list");
        a.put("--operator-catalog", "with\ncontrol.tsv");
        refused(() -> command(M3SmartReviewCommands.CODE_AGENT_MAIN, a), "newline refused");
        a.put("--operator-catalog", "approved-operators.tsv");
        a.put("--phase", "pre-build");
        refused(() -> command(M3SmartReviewCommands.BUILD_HOOK_MAIN, a), "build hook refuses operator catalog");
        a.remove("--phase");
        a.remove("--machine-evidence");
        refused(() -> command(M3SmartReviewCommands.CODE_AGENT_MAIN, a), "machine evidence cannot disappear");
        a.put("--machine-evidence", "machine.tsv");
        a.put("--require-machine-evidence", "true");
        ok(command(M3SmartReviewCommands.CODE_AGENT_MAIN, a).contains("true"), "explicit strict machine gate");
        a.put("--require-machine-evidence", "maybe");
        refused(() -> command(M3SmartReviewCommands.CODE_AGENT_MAIN, a), "strict boolean parser");
        a.put("--require-machine-evidence", "true");
        a.put("--operator-catalog", "x".repeat(4097));
        refused(() -> command(M3SmartReviewCommands.CODE_AGENT_MAIN, a), "argv option length budget");
        System.out.println("PASS: " + assertions + " original Gradle M3SmartReviewCommands operator admission checks");
    }
    private static Map<String,String> base() {
        Map<String,String> a = new LinkedHashMap<>();
        a.put("--project-dir", "workspace");
        a.put("--build-dir", "workspace/build");
        a.put("--source-root", "src");
        a.put("--preparation-report", "preparation.json");
        a.put("--atom-pattern-manifest", "atoms.tsv");
        a.put("--recipe-catalog", "recipes.tsv");
        a.put("--backend", "none");
        return a;
    }
    private static List<String> command(String owner, Map<String,String> options) {
        return M3SmartReviewCommands.command("java",new File("engine.jar"),List.of(),owner,options,false);
    }
    private static void ok(boolean pass,String name) {
        assertions++;
        if(!pass)throw new AssertionError(name);
    }
    private static void refused(Runnable code,String name) {
        assertions++;
        try { code.run(); }
        catch(IllegalArgumentException | UnsupportedOperationException e) { return; }
        throw new AssertionError("Failed to refuse: "+name);
    }
}
JAVA
javac --release 17 -encoding UTF-8 -Xlint:all -Werror -d "$WORK/classes" \
  "$SOURCE" "$PKG/M3QualityCommands.java" "$PKG/M3PolyglotCommands.java" "$PKG/M3OperatorArgsContractMain.java"
java -cp "$WORK/classes" io.synexia.gradle.quality.M3OperatorArgsContractMain
