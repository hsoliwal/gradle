#!/usr/bin/env python3
# SPDX-FileCopyrightText: 2026 Contributors to the Synexia Project (M3)
# SPDX-License-Identifier: Apache-2.0
"""Bounded original Maven SARIF CLI versus the existing Gradle review task.

Synthetic compatibility fixtures only; this is not a new CodeQL scan.
The hosted lane supplies the exact source-built Maven #376 artifact.
"""
import argparse
import base64
import hashlib
import json
import os
from pathlib import Path
import shutil
import subprocess

MAIN = 'io.synexia.maven.analysis.NormalizeCli'
RULE = 'java/source-check'
MESSAGE = 'Original descriptor finding'
HEADER = b'M3-STATIC-ANALYSIS-V1\nstatus\tPARTIAL\nrule\tseverity\tpath\tline\tcolumn\tmessage64\n'


def require(value, reason):
    if not value:
        raise RuntimeError(reason)


def sha(path):
    return hashlib.sha256(path.read_bytes()).hexdigest()


def fixture(level=None, empty_base=False):
    location = {'uri': 'src/A.java', 'uriBaseId': '%SRCROOT%', 'index': 0}
    result = {'ruleId': RULE, 'ruleIndex': 0, 'rule': {'id': RULE, 'index': 0},
              'message': {'text': MESSAGE}, 'locations': [{'physicalLocation': {
                  'artifactLocation': location, 'region': {'startLine': 1, 'startColumn': 1}}}]}
    if level is not None:
        result['level'] = level
    run = {'tool': {'driver': {'name': 'CodeQL', 'rules': [{'id': RULE,
               'defaultConfiguration': {'enabled': True, 'level': 'note'}}]}},
           'artifacts': [{'location': location}], 'invocations': [{'executionSuccessful': True}],
           'results': [result]}
    if empty_base:
        run['originalUriBaseIds'] = {}
    return (json.dumps({'version': '2.1.0', 'runs': [run]}, separators=(',', ':')) + '\n').encode()


def oracle(severity):
    return HEADER + (f'CodeQL.{RULE}\t{severity}\tsrc/A.java\t1\t1\t' +
        base64.urlsafe_b64encode(MESSAGE.encode()).decode().rstrip('=') + '\n').encode()


def no_outputs(*paths):
    require(all(not p.exists() and not p.is_symlink() for p in paths), 'refused case published output')


def verify(report, digest, expected):
    require(report.is_file() and not report.is_symlink() and report.read_bytes() == expected, 'wire bytes mismatch')
    require(digest.is_file() and not digest.is_symlink() and digest.read_bytes() == (sha(report) + '\n').encode(), 'digest mismatch')
    return sha(report)


def run(command, cwd, log, env, refused=False):
    with log.open('wb') as stream:
        process = subprocess.run([str(x) for x in command], cwd=cwd, env=env,
                                 stdout=stream, stderr=subprocess.STDOUT, timeout=900, check=False)
    output = log.read_text(errors='replace')
    if refused:
        require(process.returncode != 0 and 'unknown original SARIF source URI base' in output,
                'original URI base refusal missing: ' + str(log))
    else:
        require(process.returncode == 0, 'command failed: ' + str(log))
    return output


SETTINGS = "pluginManagement { includeBuild(providers.gradleProperty('bridgeDir').get()) }\nrootProject.name='m3-post371-sarif'\n"
BUILD = """plugins { id 'io.synexia.m3.quality' }
def normalized = tasks.named('m3NormalizeAnalyzerXml') {
  adapterJar.set(layout.projectDirectory.file('vendor/adapter.jar'))
  adapterSha256.set('%s')
  originalReport.set(layout.projectDirectory.file('fixture.sarif'))
  format.set('SARIF')
  originalStatus.set('PARTIAL')
}
tasks.named('m3ReviewAnalysis') {
  dependsOn(normalized)
  reportFile.set(normalized.flatMap { it.normalizedReport })
  expectedSha256.set(providers.fileContents(normalized.flatMap { it.normalizedSha256 }).asText.map { it.trim() })
  publishProblems.set(false)
  failOnReportedErrors.set(false)
}
"""


def qualify(adapter, work, gradle=None, overlay=None):
    work.mkdir()
    require(adapter.is_file(), 'explicit adapter required')
    require(gradle is not None or overlay is not None, 'use hosted Gradle or explicit local class overlay')
    require(gradle is None or overlay is None, 'local overlay cannot qualify actual Gradle')
    env = {k: v for k, v in os.environ.items() if k.upper() not in
           ('JAVA_TOOL_OPTIONS', 'JDK_JAVA_OPTIONS', '_JAVA_OPTIONS', 'CLASSPATH', 'GRADLE_OPTS')}
    env['GRADLE_USER_HOME'] = str(work / 'gradle-home')
    java = Path(shutil.which('java') or '').resolve(strict=True)
    require(java.is_file(), 'Java required')
    env['JAVA_HOME'] = str(java.parent.parent)
    receipt = {'status': 'HOLD', 'adapter_sha256': sha(adapter), 'cases': {}, 'real_codeql_scan': 'NOT_RUN',
               'scope': 'source-built Maven + original Gradle tasks' if gradle else 'local qualified JAR with current CLI class overlay'}
    try:
        direct_cli = [java, '-jar', adapter] if overlay is None else [java, '-cp', os.pathsep.join((str(overlay), str(adapter))), MAIN]
        for name, body, expected in [('implicit-note', fixture(), oracle('INFO')),
                                     ('explicit-warning', fixture('warning'), oracle('WARNING')),
                                     ('explicit-empty-map', fixture(empty_base=True), None)]:
            root = work / name; root.mkdir(); (root / 'src').mkdir(); (root / 'src/A.java').write_text('class A {}\n')
            original = root / 'fixture.sarif'; original.write_bytes(body)
            direct, direct_digest = root / 'direct.tsv', root / 'direct.sha256'
            run([*direct_cli, 'SARIF', 'PARTIAL', root, original, direct, direct_digest], root,
                work / (name + '-direct.log'), env, expected is None)
            if expected is None:
                no_outputs(direct, direct_digest)
            else:
                verify(direct, direct_digest, expected)
            if gradle is not None:
                (root / 'vendor').mkdir(); shutil.copyfile(adapter, root / 'vendor/adapter.jar')
                (root / 'settings.gradle').write_text(SETTINGS, encoding='utf-8')
                (root / 'build.gradle').write_text(BUILD % sha(adapter), encoding='utf-8')
                report = root / 'build/reports/m3/import/analysis.tsv'; digest = report.with_suffix('.sha256')
                command = [gradle / 'gradlew', '--no-daemon', '--no-build-cache', '--console=plain', '--stacktrace',
                           '-p', root, '-PbridgeDir=' + str(gradle / 'm3/quality-bridge')]
                if expected is None:
                    run([*command, 'm3NormalizeAnalyzerXml'], root, work / (name + '-gradle.log'), env, True)
                    no_outputs(report, digest)
                else:
                    review = [*command, '--configuration-cache', '--configuration-cache-problems=fail', 'm3ReviewAnalysis']
                    first = run(review, root, work / (name + '-gradle.log'), env)
                    require('status=PARTIAL, findings=1, errors=0' in first, 'original review receipt missing')
                    require(verify(report, digest, expected) == sha(direct), 'original Gradle report diverged')
                    again = run(review, root, work / (name + '-cache.log'), env)
                    require('Reusing configuration cache.' in again or 'Configuration cache entry reused.' in again, 'configuration cache replay missing')
                    require(verify(report, digest, expected) == sha(direct), 'replayed report diverged')
            require(original.read_bytes() == body, 'original SARIF changed')
            receipt['cases'][name] = 'REFUSED' if expected is None else sha(direct)
        receipt['status'] = 'PASS_BOUNDED_NATIVE_CROSS_FORK' if gradle else 'PASS_LOCAL_DIRECT_ONLY'
    except Exception as exc:
        receipt['blocker'] = str(exc)
        raise
    finally:
        (work / 'receipt.json').write_text(json.dumps(receipt, indent=2, sort_keys=True) + '\n')


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--adapter', type=Path, required=True)
    parser.add_argument('--work', type=Path, required=True)
    parser.add_argument('--gradle', type=Path)
    parser.add_argument('--overlay', type=Path, help='local direct-only qualification with exact current CLI class overlay')
    args = parser.parse_args()
    qualify(args.adapter.resolve(), args.work.resolve(), args.gradle.resolve() if args.gradle else None,
            args.overlay.resolve() if args.overlay else None)
