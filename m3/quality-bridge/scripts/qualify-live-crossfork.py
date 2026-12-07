#!/usr/bin/env python3
# SPDX-FileCopyrightText: 2026 Contributors to the Synexia Project (M3)
# SPDX-License-Identifier: Apache-2.0
"""Qualify the existing Maven CodeClustering/LSP and SARIF owners through Gradle."""
import hashlib
import json
import os
from pathlib import Path
import re
import shutil
import subprocess
import sys
import tempfile
import unittest

MAVEN = '9708f347d7efa09d0da0b25524637639a09c0e5d'
CLUSTER = 'org.apache.maven.plugins.clustering.CodeClustering'
NORMALIZE = 'io.synexia.maven.analysis.NormalizeCli'
REPORTS = ('ATOM_HASHES.tsv', 'CLUSTERS.tsv', 'PLANE_SUMMARY.tsv', 'FILE_PAIRS.tsv', 'FILE_CLUSTERS.tsv')
HEADER = 'path\tkind\tsymbol\ttokens\texact\tlogic\tstructure\tsimhash\tline\tend_line'
MODULES = {'code-clustering': 'maven-code-clustering-plugin', 'code-clustering-lsp': 'maven-code-clustering-lsp',
           'm3-polyglot-maven-plugin': 'm3-polyglot-maven-plugin', 'm3-analyzer-report-adapter': 'm3-analyzer-report-adapter'}


def require(ok, reason):
    if not ok:
        raise RuntimeError(reason)


def digest(path):
    with path.open('rb') as f:
        return hashlib.file_digest(f, 'sha256').hexdigest()


def lsp(log):
    require(re.search(r'language server cdt\b[^\r\n]*:\s*1 files,\s*[1-9][0-9]* atoms', log), 'real CDT receipt missing')
    require('files go to the built-in front ends' not in log and not re.search(r'language server cdt\b[^\r\n]*failed', log), 'LSP fallback')


def manifest(java, args):
    fields = [str(x) for x in [java, *args]]
    require(len(fields[0]) <= 1024 and all(x and len(x) <= 4000 and not any(ord(c) < 32 or ord(c) == 127 for c in x) for x in fields), 'invalid manifest field')
    return 'M3-POLYGLOT-TASKS-V1\ntask\tcluster\t' + fields[0] + '\t.\n' + ''.join('arg\tcluster\t' + x + '\n' for x in fields[1:])


def compare(left, right):
    for name in REPORTS:
        a, b = left / name, right / name
        require(a.is_file() and b.is_file() and a.stat().st_size and a.read_bytes() == b.read_bytes(), 'report mismatch: ' + name)
    rows = (left / REPORTS[0]).read_text(encoding='utf-8').splitlines()
    symbols = [x.split('\t')[2] for x in rows[1:] if len(x.split('\t')) == 10]
    require(rows and rows[0] == HEADER and all(any(name in symbol for symbol in symbols) for name in ('sum_fixture', 'twice_fixture')), 'source symbol absent')
    return {name: digest(left / name) for name in REPORTS}


def qualify(maven, gradle, work):
    work.mkdir()  # fresh, never admit old reports
    receipt = {'maven': MAVEN, 'status': 'HOLD', 'lanes': {}, 'real_codeql_scan': 'NOT_RUN'}
    env = {k: v for k, v in os.environ.items() if not k.upper().startswith('CLUSTERING_LSP_') and k not in ('JAVA_TOOL_OPTIONS', 'JDK_JAVA_OPTIONS', '_JAVA_OPTIONS', 'CDT_HOME')}

    def run(label, args, cwd=work, refusal=None):
        path = work / (label + '.log')
        with path.open('wb') as out:
            result = subprocess.run([str(x) for x in args], cwd=cwd, env=env, stdout=out, stderr=subprocess.STDOUT, timeout=1500, check=False)
        log = path.read_text(encoding='utf-8', errors='replace')
        require((result.returncode == 0) if refusal is None else (result.returncode != 0 and refusal in log), 'unexpected result: ' + label)
        return log

    try:
        def head(root):
            return subprocess.check_output(['git', '-C', str(root), 'rev-parse', 'HEAD'], text=True).strip()
        require(head(maven) == MAVEN, 'wrong Maven source head')
        receipt['gradle'] = head(gradle)
        for root in (maven, gradle):
            require(not subprocess.check_output(['git', '-C', str(root), 'status', '--porcelain', '--untracked-files=no'], text=True).strip(), 'dirty source')
        java, mvn, clangd = (Path(shutil.which(x) or '').resolve(strict=True) for x in ('java', 'mvn', 'clangd'))
        require(all(x.is_file() for x in (java, mvn, clangd)), 'missing host tools')
        receipt['host_tools_sha256'] = {x.name: digest(x) for x in (java, mvn, clangd)}
        env['JAVA_HOME'] = str(java.parent.parent)
        common = [mvn, '-B', '-ntp', '-Dmaven.repo.local=' + str(work / 'm2')]
        jars = {}
        for mod, artifact in MODULES.items():
            pom = maven / 'tools' / mod / 'pom.xml'
            run('build-' + mod, [*common, '-f', pom, 'clean', 'install'], cwd=pom.parent)
            jars[mod] = pom.parent / 'target' / (artifact + '-0.1.0-SNAPSHOT.jar')
        receipt['artifact_sha256'] = {k: digest(v) for k, v in jars.items()}
        cpfile = work / 'classpath.txt'
        run('classpath', [*common, '-f', maven / 'tools/code-clustering-lsp/pom.xml', 'dependency:build-classpath', '-Dmdep.includeScope=compile', '-Dmdep.outputFile=' + str(cpfile)])
        deps = [Path(x) for x in cpfile.read_text(encoding='utf-8').strip().split(os.pathsep) if x]
        require(deps and all(x.is_file() for x in deps), 'missing original LSP dependencies')
        receipt['classpath_sha256'] = {str(p): digest(p) for p in deps}
        cp = os.pathsep.join(str(p) for p in [jars['code-clustering'], jars['code-clustering-lsp'], *deps])
        source = work / 'source'; source.mkdir()
        (source / 'fixture.c').write_text('int sum_fixture(int x, int y) { int z = x + y; return z; }\nint twice_fixture(int x) { return x + x; }\n', encoding='utf-8')
        base = ['-Dfile.encoding=UTF-8', '-Dclustering.lsp.profiles=cdt', '-Dclustering.lsp.cdt.command="' + str(clangd) + '"', '-cp', cp, CLUSTER, 'cluster']
        direct, via = work / 'direct', work / 'via-gradle'
        lsp(run('direct-lsp', [java, *base, direct, source]))
        (work / 'm3-build.tsv').write_text(manifest(java, [*base, via, source]), encoding='utf-8')
        (work / 'settings.gradle').write_text("pluginManagement { includeBuild(providers.gradleProperty('bridgeDir').get()) }\nrootProject.name='m3-current-crossfork'\n", encoding='utf-8')
        (work / 'build.gradle').write_text("""plugins { id 'io.synexia.m3.quality' }
['m3PolyglotPlan','m3PolyglotRun'].each { n ->
  tasks.named(n) {
    engineJar.set(file(providers.gradleProperty('engineJar').get()))
    engineSha256.set(providers.gradleProperty('engineSha').get())
    javaExecutable.set(providers.gradleProperty('javaPath').get())
    target.set('cluster'); timeoutSeconds.set(120)
    incremental.set(false); providerReuse.set(false); approveRewriteApply.set(false)
  }
}
tasks.named('m3NormalizeAnalyzerXml') {
  adapterJar.set(file(providers.gradleProperty('adapterJar').get()))
  adapterSha256.set(providers.gradleProperty('adapterSha').get())
  javaExecutable.set(providers.gradleProperty('javaPath').get())
  projectRoot.set(layout.projectDirectory)
  originalReport.set(layout.projectDirectory.file(providers.gradleProperty('original').orElse('fixture.sarif')))
  format.set('SARIF'); originalStatus.set('PARTIAL')
  normalizedReport.set(layout.projectDirectory.file('gradle.tsv'))
  normalizedSha256.set(layout.projectDirectory.file('gradle.sha256'))
}
""", encoding='utf-8')
        engine, adapter = jars['m3-polyglot-maven-plugin'], jars['m3-analyzer-report-adapter']
        g = [gradle / 'gradlew', '--no-daemon', '--no-build-cache', '--stacktrace', '--console=plain', '-p', work,
             '-PbridgeDir=' + str(gradle / 'm3/quality-bridge'), '-PengineJar=' + str(engine), '-PadapterJar=' + str(adapter), '-PjavaPath=' + str(java)]
        ep, ap = '-PengineSha=' + digest(engine), '-PadapterSha=' + digest(adapter)
        run('plan', [*g, ep, ap, 'm3PolyglotPlan']); require(not via.exists(), 'plan executed')
        run('bad-engine', [*g, '-PengineSha=' + '0'*64, ap, 'm3PolyglotRun'], refusal='M3 polyglot engine SHA-256 mismatch')
        require(not via.exists(), 'wrong engine pin published')
        lsp(run('gradle-lsp', [*g, ep, ap, 'm3PolyglotRun']))
        receipt['lsp_reports_sha256'] = compare(direct, via)
        shutil.rmtree(via)
        lsp(run('gradle-lsp-repeat', [*g, ep, ap, 'm3PolyglotRun']))
        require(compare(direct, via) == receipt['lsp_reports_sha256'], 'unstable reports')
        receipt['lanes']['real_cdt_through_gradle'] = 'PASS'
        original = work / 'fixture.sarif'
        shutil.copyfile(maven / 'tools/m3-analyzer-report-adapter/src/test/resources/sarif/basic.sarif', original)
        run('direct-sarif', [java, '-cp', adapter, NORMALIZE, 'SARIF', 'PARTIAL', work, original, work/'direct.tsv', work/'direct.sha256'])
        run('bad-adapter', [*g, ep, '-PadapterSha=' + '0'*64, 'm3NormalizeAnalyzerXml'], refusal='M3 analyzer adapter binary does not match its SHA-256 pin')
        require(not (work/'gradle.tsv').exists(), 'wrong adapter pin published')
        run('gradle-sarif', [*g, ep, ap, 'm3NormalizeAnalyzerXml'])
        sha = digest(work/'direct.tsv')
        require((work/'direct.tsv').read_bytes() == (work/'gradle.tsv').read_bytes() and all((work/(x+'.sha256')).read_text().strip() == sha for x in ('direct','gradle')), 'SARIF parity')
        require(all(x in (work/'direct.tsv').read_text() for x in ('M3-STATIC-ANALYSIS-V1','PARTIAL','CodeQL','WARNING')), 'SARIF status or finding lost')
        receipt['sarif_sha256'] = sha
        receipt['lanes']['synthetic_sarif'] = 'PASS'
        for name in ('gradle.tsv', 'gradle.sha256'):
            shutil.copyfile(work / name, work / ('accepted-' + name))
        # Original Maven #370 must refuse an alias even when its target is project-local.
        real = work/'real'; real.mkdir(); shutil.copyfile(original, real/'fixture.sarif')
        (work/'alias').symlink_to(real, target_is_directory=True)
        for p in (work/'gradle.tsv',work/'gradle.sha256'): p.unlink()
        run('alias-refusal', [*g, ep, ap, '-Poriginal=alias/fixture.sarif', 'm3NormalizeAnalyzerXml'], refusal='symlinked input ancestor refused')
        require(not (work/'gradle.tsv').exists() and not (work/'gradle.sha256').exists(), 'linked report published')
        receipt['lanes']['maven370_input_alias_refusal'] = 'PASS'
        receipt['status'] = 'PASS_BOUNDED_LANES'
    except Exception as exc:
        receipt['blocker'] = str(exc)
        raise
    finally:
        (work/'receipt.json').write_text(json.dumps(receipt, indent=2, sort_keys=True)+'\n', encoding='utf-8')


class Gates(unittest.TestCase):
    def test_manifest(self):
        self.assertIn('arg\tcluster\ta b\n', manifest('/jdk 21/java',['a b']))
        for bad in ('', 'x\ny', 'x\ty', 'x\x00y', 'x'*4001):
            with self.assertRaises(RuntimeError): manifest('java',[bad])
    def test_lsp(self):
        lsp('language server cdt [/bin/clangd]: 1 files, 2 atoms')
        for bad in ('', 'language server cdt [clangd]: 1 files, 0 atoms', 'language server cdt [clangd] failed; its 1 files go to the built-in front ends'):
            with self.assertRaises(RuntimeError): lsp(bad)
    def test_reports(self):
        with tempfile.TemporaryDirectory() as t:
            a,b=Path(t)/'a',Path(t)/'b'; a.mkdir(); b.mkdir()
            for p in (a,b):
                for n in REPORTS: (p/n).write_text('data\n')
                (p/REPORTS[0]).write_text(HEADER+'\nfixture.c\tMETHOD\tsum_fixture\t12\te\tl\ts\tf\t1\t1\nfixture.c\tMETHOD\ttwice_fixture\t12\te\tl\ts\tf\t2\t2\n')
            self.assertEqual(set(compare(a,b)),set(REPORTS))
            (b/REPORTS[1]).write_text('different')
            with self.assertRaises(RuntimeError): compare(a,b)


if __name__ == '__main__':
    if sys.argv[1:] == ['--self-test']:
        unittest.main(argv=[sys.argv[0]])
    else:
        require(len(sys.argv)==4, 'usage: qualify-live-crossfork.py MAVEN GRADLE FRESH_WORK')
        qualify(*(Path(x).resolve() for x in sys.argv[1:]))
