#!/usr/bin/env python3
# SPDX-FileCopyrightText: 2026 Contributors to the Synexia Project (M3)
# SPDX-License-Identifier: Apache-2.0
"""Qualify the existing Maven CodeClustering/LSP and SARIF owners through Gradle."""
import base64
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


MAVEN_BLOBS = {
    'tools/code-clustering/src/main/java/org/apache/maven/plugins/clustering/CodeClustering.java': 'ddb778f5e143bcbb0b35e46ca8dfcfdfc61e77b4',
    'tools/code-clustering/src/main/java/org/apache/maven/plugins/clustering/PlaneTables.java': '174290bff8585db56e413eaeafe5fea08b056d27',
    'tools/code-clustering-lsp/src/main/java/org/apache/maven/plugins/clustering/lsp/LspFrontEnd.java': '0792dfc155a08a7bbcd454da37d64b16d9cedd06',
    'tools/code-clustering-lsp/src/main/java/org/apache/maven/plugins/clustering/lsp/LspSession.java': 'da34e093517542bcce3ccd6667f783bbaae8eeec',
    'tools/m3-analyzer-report-adapter/src/main/java/io/synexia/maven/analysis/NormalizeCli.java': 'a7972988d0c39b1615a7afeeb933a391162d9487',
    'tools/m3-analyzer-report-adapter/src/main/java/io/synexia/maven/analysis/AnalyzerXmlNormalizer.java': '5b5d8b499f115279617a3f5a56100e389130f29c',
    'tools/m3-analyzer-report-adapter/src/main/java/io/synexia/maven/analysis/SarifJsonReader.java': '09417a388ecf483c18650fb1241afd8f66871b77',
    'tools/m3-analyzer-report-adapter/src/test/resources/sarif/basic.sarif': 'd2ffacd851ecb8d38d2246565ceb1235388f1096',
    'tools/m3-polyglot-maven-plugin/src/main/java/io/synexia/maven/polyglot/TaskRunner.java': 'd5d278728c56a85f59b07f0a63a88ac6979a1a40',
    'tools/m3-polyglot-maven-plugin/src/main/java/io/synexia/maven/polyglot/TaskManifest.java': '6553849908c678bd8b998b4fab96294fa5b73801',
}

GRADLE_BLOBS = {
    'gradlew': '203529cbc6f40b75a82fe2b6a6e3f8d5bc2efd55',
    'gradle/wrapper/gradle-wrapper.properties': 'bdc1ff0ac9436f4bd4b16d230d99864e7b0503de',
    'm3/quality-bridge/src/main/java/io/synexia/gradle/quality/M3QualityPlugin.java': 'bd5defcf06a1d9cec38a2445f5f6324ee6232c41',
    'm3/quality-bridge/src/main/java/io/synexia/gradle/quality/M3PolyglotManifestTask.java': '3324328b8ba82b79ad9d911085acc60d13c96dc2',
    'm3/quality-bridge/src/main/java/io/synexia/gradle/quality/M3PolyglotCommands.java': '2c520c6050459ad233ea31e7c5517bf7cbcfe768',
    'm3/quality-bridge/src/main/java/io/synexia/gradle/quality/M3NormalizeAnalyzerXmlTask.java': 'f7c9267f87c7da3f73e34467c7619fcd50ad8279',
    'm3/quality-bridge/src/main/java/io/synexia/gradle/quality/M3AnalysisV1.java': '10e928577d6c39e5e3c757735ce26075652454c1',
    'm3/quality-bridge/src/main/java/io/synexia/gradle/quality/M3AnalyzerAdapterCommands.java': '3e80d77a9e0a58cf47bd355a6f773ae567e0a1c0',
}

def require(ok, reason):
    if not ok:
        raise RuntimeError(reason)


def digest(path):
    with path.open('rb') as f:
        return hashlib.file_digest(f, 'sha256').hexdigest()


def lsp(log, executable=None):
    # The original LspFrontEnd prints its List<String> command. Match the
    # complete command, not an executable substring or a success-like log.
    matches = re.findall(r'language server cdt\s+\[([^\r\n]*)\]:\s*1 files,\s*([1-9][0-9]*) atoms\s*$', log, re.MULTILINE)
    require(len(matches) == 1, 'exactly one real CDT receipt required')
    if executable is not None:
        require(matches[0][0] == str(executable), 'CDT executable identity mismatch')
    require('files go to the built-in front ends' not in log and not re.search(r'language server cdt\b[^\r\n]*failed', log), 'LSP fallback')


def sarif_oracle(work):
    """One exact source-owned fixture, not a replacement SARIF parser."""
    expected = ('M3-STATIC-ANALYSIS-V1\nstatus\tPARTIAL\n'
                'rule\tseverity\tpath\tline\tcolumn\tmessage64\n'
                'CodeQL.java/demo-rule\tWARNING\tsrc/main/java/io/synexia/maven/analysis/NormalizeCli.java\t1\t1\t'
                + base64.urlsafe_b64encode(b'Original CodeQL demo warning').decode('ascii').rstrip('=') + '\n').encode('utf-8')
    for owner in ('direct', 'gradle'):
        report, sidecar = work / (owner + '.tsv'), work / (owner + '.sha256')
        require(report.read_bytes() == expected, 'SARIF exact fixture mismatch: ' + owner)
        require(sidecar.read_text(encoding='utf-8').strip() == digest(report), 'SARIF digest mismatch: ' + owner)
    return digest(work / 'direct.tsv')


def git(root, *args):
    return subprocess.check_output(['git', '-C', str(root), *args], text=True).strip()


def verify_tracked_source(root, revision=None, blobs=None, untracked='no'):
    actual = git(root, 'rev-parse', 'HEAD')
    require(revision is None or actual == revision, 'wrong source head: ' + str(root))
    # Git status alone intentionally hides assume-unchanged and skip-worktree entries.
    # Read NUL-delimited records so unusual tracked filenames cannot hide a flag.
    entries = subprocess.check_output(['git', '-C', str(root), 'ls-files', '-v', '-z'])
    for entry in entries.split(b'\0'):
        if entry:
            require(len(entry) > 2 and entry[1:2] == b' ' and not entry[:1].islower()
                    and entry[:1] != b'S', 'hidden tracked source: ' + os.fsdecode(entry[2:]))
    require(not git(root, 'status', '--porcelain', '--untracked-files=' + untracked),
            'dirty or untracked source: ' + str(root))
    for name, expected in (blobs or {}).items():
        require(git(root, 'rev-parse', 'HEAD:' + name) == expected, 'source owner blob mismatch: ' + name)
        # Git may normalize line endings or filters when comparing a working file.
        # The compiler consumes raw bytes, not the normalized index representation.
        path = root / name
        require(path.is_file() and path.resolve() == root.resolve() / name,
                'source owner is not a regular unaliased file: ' + name)
        require(git(root, 'hash-object', '--no-filters', '--', name) == expected,
                'source owner working bytes mismatch: ' + name)
    return actual


def verify_checkout(root, revision=None, blobs=None):
    actual = verify_tracked_source(root, revision, blobs, untracked='all')
    require(not git(root, 'clean', '-ndx'), 'ignored/generated files in sealed source: ' + str(root))
    return actual


def assert_plan_cache(log):
    require(re.search(r'(?m)^\s*(?:Reusing configuration cache\.|Configuration cache entry reused\.)\s*$', log),
            'no native Gradle configuration-cache reuse receipt')


def assert_no_outputs(work, *names):
    require(all(not (work / n).exists() and not (work / n).is_symlink() for n in names), 'unexpected output: ' + ', '.join(names))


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
    env = {k: v for k, v in os.environ.items() if not k.upper().startswith('CLUSTERING_LSP_') and k.upper() not in ('JAVA_TOOL_OPTIONS', 'JDK_JAVA_OPTIONS', '_JAVA_OPTIONS', 'CDT_HOME', 'MAVEN_OPTS', 'GRADLE_OPTS', 'CLASSPATH', 'MAVEN_ARGS')}
    env['GRADLE_USER_HOME'] = str(work / 'gradle-home')

    def run(label, args, cwd=work, refusal=None):
        path = work / (label + '.log')
        with path.open('wb') as out:
            result = subprocess.run([str(x) for x in args], cwd=cwd, env=env, stdout=out, stderr=subprocess.STDOUT, timeout=1500, check=False)
        log = path.read_text(encoding='utf-8', errors='replace')
        require((result.returncode == 0) if refusal is None else (result.returncode != 0 and refusal in log), 'unexpected result: ' + label)
        return log

    try:
        verify_checkout(maven, MAVEN, MAVEN_BLOBS)
        receipt['gradle'] = verify_checkout(gradle, blobs=GRADLE_BLOBS)
        receipt['source_owner_blobs'] = {'maven': MAVEN_BLOBS, 'gradle': GRADLE_BLOBS}
        receipt['lanes']['source_custody'] = 'PASS'
        require(not any(work == root or root in work.parents for root in (maven, gradle)), 'qualification workspace must be outside sealed source')
        java, mvn, clangd = (Path(shutil.which(x) or '').resolve(strict=True) for x in ('java', 'mvn', 'clangd'))
        require(all(x.is_file() for x in (java, mvn, clangd)), 'missing host tools')
        wrapper = gradle / 'gradlew'
        require(wrapper.is_file() and os.access(wrapper, os.X_OK), 'missing executable Gradle wrapper')
        receipt['host_tools_sha256'] = {name: digest(tool) for name, tool in zip(('java', 'mvn', 'clangd', 'gradlew'), (java, mvn, clangd, wrapper))}
        env['JAVA_HOME'] = str(java.parent.parent)
        env['PATH'] = os.pathsep.join([str(java.parent), str(clangd.parent), env.get('PATH', '')])
        for tool, version_arg in ((java, '-version'), (mvn, '-version'), (clangd, '--version')):
            run(tool.name + '-version', [tool, version_arg])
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
        receipt['fixture_c_sha256'] = digest(source / 'fixture.c')
        lsp(run('direct-lsp', [java, *base, direct, source]), clangd)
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
        run('discovery', [*g, ep, ap, 'tasks'])
        assert_no_outputs(work, 'via-gradle')
        run('plan', [*g, ep, ap, 'm3PolyglotPlan'])
        assert_no_outputs(work, 'via-gradle')
        receipt['lanes']['lazy_plan'] = 'PASS'
        cache_plan = [*g, ep, ap, '--configuration-cache', '--configuration-cache-problems=fail', 'm3PolyglotPlan']
        run('plan-configuration-cache-first', cache_plan)
        assert_no_outputs(work, 'via-gradle')
        assert_plan_cache(run('plan-configuration-cache-reuse', cache_plan))
        assert_no_outputs(work, 'via-gradle')
        receipt['lanes']['plan_configuration_cache'] = 'PASS'
        run('bad-engine', [*g, '-PengineSha=' + '0'*64, ap, 'm3PolyglotRun'], refusal='M3 polyglot engine SHA-256 mismatch')
        assert_no_outputs(work, 'via-gradle')
        lsp(run('gradle-lsp', [*g, ep, ap, 'm3PolyglotRun']), clangd)
        receipt['lsp_reports_sha256'] = compare(direct, via)
        shutil.rmtree(via)
        lsp(run('gradle-lsp-repeat', [*g, ep, ap, 'm3PolyglotRun']), clangd)
        require(compare(direct, via) == receipt['lsp_reports_sha256'], 'unstable reports')
        require(digest(source / 'fixture.c') == receipt['fixture_c_sha256'], 'source fixture changed')
        receipt['lanes']['real_cdt_through_gradle'] = 'PASS'
        original = work / 'fixture.sarif'
        fixture = maven / 'tools/m3-analyzer-report-adapter/src/test/resources/sarif/basic.sarif'
        require(git(maven, 'rev-parse', 'HEAD:tools/m3-analyzer-report-adapter/src/test/resources/sarif/basic.sarif') == 'd2ffacd851ecb8d38d2246565ceb1235388f1096', 'wrong SARIF fixture blob')
        shutil.copyfile(fixture, original)
        receipt['sarif_fixture_sha256'] = digest(original)
        run('direct-sarif', [java, '-cp', adapter, NORMALIZE, 'SARIF', 'PARTIAL', work, original, work/'direct.tsv', work/'direct.sha256'])
        run('bad-adapter', [*g, ep, '-PadapterSha=' + '0'*64, 'm3NormalizeAnalyzerXml'], refusal='M3 analyzer adapter binary does not match its SHA-256 pin')
        assert_no_outputs(work, 'gradle.tsv', 'gradle.sha256')
        run('gradle-sarif', [*g, ep, ap, 'm3NormalizeAnalyzerXml'])
        sha = sarif_oracle(work)
        require(digest(original) == receipt['sarif_fixture_sha256'], 'SARIF fixture changed')
        receipt['sarif_sha256'] = sha
        receipt['lanes']['synthetic_sarif'] = 'PASS'
        for name in ('gradle.tsv', 'gradle.sha256'):
            shutil.copyfile(work / name, work / ('accepted-' + name))
        # Original Maven #370 must refuse an alias even when its target is project-local.
        real = work/'real'; real.mkdir(); shutil.copyfile(original, real/'fixture.sarif')
        (work/'alias').symlink_to(real, target_is_directory=True)
        for p in (work/'gradle.tsv',work/'gradle.sha256'): p.unlink()
        run('alias-refusal', [*g, ep, ap, '-Poriginal=alias/fixture.sarif', 'm3NormalizeAnalyzerXml'], refusal='symlinked input ancestor refused')
        assert_no_outputs(work, 'gradle.tsv', 'gradle.sha256')
        receipt['lanes']['maven370_input_alias_refusal'] = 'PASS'
        # Native builds legitimately generate files. Recheck tracked source and raw
        # pinned owner bytes without treating generated output as source drift.
        verify_tracked_source(maven, MAVEN, MAVEN_BLOBS)
        verify_tracked_source(gradle, receipt['gradle'], GRADLE_BLOBS)
        receipt['lanes']['source_custody_after_build'] = 'PASS'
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

    def test_lsp_exact_executable_and_single_receipt(self):
        good = 'INFO: language server cdt [/bin/clangd]: 1 files, 2 atoms'
        lsp(good, '/bin/clangd')
        for bad in (good.replace('/bin/clangd', '/bin/clangd-other'),
                    good + '\n' + good, good.replace('1 files', '2 files'),
                    good.replace('[/bin/clangd]', '[/other,/bin/clangd]')):
            with self.assertRaises(RuntimeError): lsp(bad, '/bin/clangd')
    def test_sarif_exact_oracle(self):
        with tempfile.TemporaryDirectory() as t:
            p = Path(t)
            good = ('M3-STATIC-ANALYSIS-V1\nstatus\tPARTIAL\nrule\tseverity\tpath\tline\tcolumn\tmessage64\n'
                    'CodeQL.java/demo-rule\tWARNING\tsrc/main/java/io/synexia/maven/analysis/NormalizeCli.java\t1\t1\t'
                    'T3JpZ2luYWwgQ29kZVFMIGRlbW8gd2FybmluZw\n')
            def both(value):
                for owner in ('direct', 'gradle'):
                    (p/(owner+'.tsv')).write_text(value)
                    (p/(owner+'.sha256')).write_text(digest(p/(owner+'.tsv'))+'\n')
            both(good); self.assertEqual(sarif_oracle(p), digest(p/'direct.tsv'))
            for bad in (good.replace('PARTIAL','COMPLETE'), good.replace('\t1\t1\t','\t2\t1\t'), good.replace('WARNING','ERROR'), good + good.splitlines()[-1] + '\n'):
                both(bad)
                with self.assertRaises(RuntimeError): sarif_oracle(p)
            both(good); (p/'gradle.sha256').write_text('0'*64)
            with self.assertRaises(RuntimeError): sarif_oracle(p)
    def test_source_checkout_refusal(self):
        with tempfile.TemporaryDirectory() as t:
            p=Path(t); subprocess.run(['git','init','-q',str(p)],check=True)
            (p/'.gitignore').write_text('ignored\n'); (p/'source').write_text('initial')
            subprocess.run(['git','-C',str(p),'add','.'],check=True)
            subprocess.run(['git','-C',str(p),'-c','user.name=Fixture','-c','user.email=fixture@example.invalid','commit','-qm','fixture'],check=True)
            head=verify_checkout(p)
            self.assertEqual(verify_checkout(p, head, {'source': git(p, 'rev-parse', 'HEAD:source')}), head)
            with self.assertRaises(RuntimeError): verify_checkout(p, head, {'source': '0'*40})
            with self.assertRaises(RuntimeError): verify_checkout(p, '0'*40)
            for name in ('ignored','untracked'):
                (p/name).write_text('x')
                with self.assertRaises(RuntimeError): verify_checkout(p, head)
                (p/name).unlink()
            (p/'source').write_text('changed')
            with self.assertRaises(RuntimeError): verify_checkout(p, head)
    def test_hidden_index_entries_refused_at_both_boundaries(self):
        with tempfile.TemporaryDirectory() as t:
            root = Path(t)
            git(root, 'init', '-q')
            (root / 'owner.txt').write_bytes(b'original\n')
            (root / 'other\nfile.txt').write_bytes(b'other\n')
            git(root, 'add', '.')
            git(root, '-c', 'user.name=Fixture', '-c', 'user.email=fixture@example.invalid', 'commit', '-qm', 'fixture')
            head = verify_checkout(root)
            blobs = {'owner.txt': git(root, 'rev-parse', 'HEAD:owner.txt')}
            for flag in ('assume-unchanged', 'skip-worktree'):
                for name in ('owner.txt', 'other\nfile.txt'):
                    with self.subTest(flag=flag, name=name):
                        git(root, 'update-index', '--' + flag, '--', name)
                        original = (root / name).read_bytes()
                        (root / name).write_bytes(b'changed\n')
                        self.assertFalse(git(root, 'status', '--porcelain', '--untracked-files=all'))
                        for gate in (verify_checkout, verify_tracked_source):
                            with self.assertRaisesRegex(RuntimeError, 'hidden tracked source'):
                                gate(root, head, blobs)
                        (root / name).write_bytes(original)
                        git(root, 'update-index', '--no-' + flag, '--', name)
            self.assertEqual(verify_checkout(root, head, blobs), head)

    def test_raw_owner_bytes_and_postbuild_boundary(self):
        with tempfile.TemporaryDirectory() as t:
            root = Path(t)
            git(root, 'init', '-q')
            git(root, 'config', 'core.autocrlf', 'false')
            (root / '.gitattributes').write_text('owner.txt text eol=crlf\n')
            (root / '.gitignore').write_text('generated/\n')
            owner = root / 'owner.txt'
            owner.write_bytes(b'original\n')
            git(root, 'add', '.')
            git(root, '-c', 'user.name=Fixture', '-c', 'user.email=fixture@example.invalid', 'commit', '-qm', 'fixture')
            head = git(root, 'rev-parse', 'HEAD')
            blobs = {'owner.txt': git(root, 'rev-parse', 'HEAD:owner.txt')}
            owner.unlink()
            git(root, 'checkout', '--', 'owner.txt')
            self.assertEqual(owner.read_bytes(), b'original\r\n')
            self.assertFalse(git(root, 'status', '--porcelain', '--untracked-files=all'))
            for gate in (verify_checkout, verify_tracked_source):
                with self.assertRaisesRegex(RuntimeError, 'source owner working bytes mismatch'):
                    gate(root, head, blobs)
            # The positive fixture has an LF checkout policy, not a normalized CRLF working copy.
            (root / '.gitattributes').write_text('owner.txt text eol=lf\n')
            owner.write_bytes(b'original\n')
            git(root, 'add', '.gitattributes', 'owner.txt')
            git(root, '-c', 'user.name=Fixture', '-c', 'user.email=fixture@example.invalid', 'commit', '-qm', 'LF fixture')
            head = git(root, 'rev-parse', 'HEAD')
            self.assertEqual(verify_checkout(root, head, blobs), head)
            generated = root / 'generated'
            generated.mkdir()
            (generated / 'artifact.jar').write_bytes(b'build output')
            with self.assertRaisesRegex(RuntimeError, 'ignored/generated'):
                verify_checkout(root, head, blobs)
            self.assertEqual(verify_tracked_source(root, head, blobs), head)
            owner.write_bytes(b'changed\n')
            with self.assertRaisesRegex(RuntimeError, 'dirty or untracked source'):
                verify_tracked_source(root, head, blobs)

    def test_plan_cache_and_output_refusal(self):
        assert_plan_cache('Reusing configuration cache.\n')
        assert_plan_cache('Configuration cache entry reused.\n')
        for bad in ('', 'Configuration cache entry stored.', 'not Reusing configuration cache.'):
            with self.assertRaises(RuntimeError): assert_plan_cache(bad)
        with tempfile.TemporaryDirectory() as t:
            p=Path(t); assert_no_outputs(p,'report','digest')
            for name in ('report','digest'):
                (p/name).symlink_to(p/'absent')
                with self.assertRaises(RuntimeError): assert_no_outputs(p,'report','digest')
                (p/name).unlink()


if __name__ == '__main__':
    if sys.argv[1:] == ['--self-test']:
        unittest.main(argv=[sys.argv[0]])
    else:
        require(len(sys.argv)==4, 'usage: qualify-live-crossfork.py MAVEN GRADLE FRESH_WORK')
        qualify(*(Path(x).resolve() for x in sys.argv[1:]))
