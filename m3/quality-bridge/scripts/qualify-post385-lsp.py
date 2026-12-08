#!/usr/bin/env python3
# SPDX-FileCopyrightText: 2026 Contributors to the Synexia Project (M3)
# SPDX-License-Identifier: Apache-2.0
"""Current original Maven LSP #385 through existing Gradle clustering owners.

The standalone witness uses the original Gradle pin/argv helpers, NOT a Gradle task.
With --gradle, the actual receiving task must independently execute and replay.
"""
import argparse
import csv
import hashlib
import json
import os
from pathlib import Path
import re
import shutil
import subprocess

MAIN = 'org.apache.maven.plugins.clustering.CodeClustering'
WITNESS = 'io.synexia.gradle.quality.M3ClusteringArgvWitness'
REPORTS = ('ATOM_HASHES.tsv', 'CLUSTERS.tsv', 'PLANE_SUMMARY.tsv', 'FILE_PAIRS.tsv', 'FILE_CLUSTERS.tsv')
FIXTURE = ('int sum_fixture(int x, int y) { int z = x + y; return z; }\n'
           'int twice_fixture(int x) { return x + x; }\n').encode()


def require(ok, reason):
    if not ok:
        raise RuntimeError(reason)


def sha(path):
    with path.open('rb') as f:
        return hashlib.file_digest(f, 'sha256').hexdigest()


def run(command, root, log, env, refusal=None):
    with log.open('wb') as out:
        process = subprocess.run([str(a) for a in command], cwd=root, env=env,
                                 stdout=out, stderr=subprocess.STDOUT, timeout=600, check=False)
    result = log.read_text(encoding='utf-8', errors='replace')
    require(process.returncode == 0 if refusal is None else process.returncode != 0 and refusal in result,
            'unexpected exit: ' + str(log))
    return result


def receipts(log, mode, command):
    positive = re.findall(r'language server cdt\s+\[([^\r\n]*)\]:\s*1 files,\s*2 atoms\s*$', log, re.MULTILINE)
    fallback = re.findall(r'language server cdt\s+\[([^\r\n]*)\] failed[^\r\n]*files go to the built-in front ends', log)
    if mode == 'live':
        require(positive == [command] and not fallback, 'actual selected clangd receipt missing or fallback used')
    elif mode == 'failed-init':
        require(not positive and fallback == [command], 'original failed-initialization fallback receipt missing')
    else:
        require(not positive and not fallback and 'language server cdt' not in log, 'unselected server invoked')


def task_receipt(log):
    require(re.search(r'(?m)^> Task :m3CodeClustering\s*$', log) is not None,
            'actual Gradle clustering task execution missing')


def reports(path, expected=None):
    require(path.is_dir() and not path.is_symlink(), 'missing report directory')
    values = {}
    for name in REPORTS:
        f = path / name
        require(f.is_file() and not f.is_symlink() and f.stat().st_size > 0, 'missing report ' + name)
        values[name] = sha(f)
    if expected is not None:
        require(values == expected, 'original five-report parity failed: ' + str(path))
    return values


def assert_no_published_reports(target):
    # Gradle may create a declared @OutputDirectory before invoking the task.
    # An absent or empty real directory is not a published report.
    require(not target.is_symlink() and (not target.exists()
            or (target.is_dir() and not any(target.iterdir()))),
            'incorrect engine pin published reports')


def positive_atoms(output):
    with (output / 'ATOM_HASHES.tsv').open(encoding='utf-8', newline='') as f:
        reader = csv.DictReader(f, delimiter='\t')
        require(reader.fieldnames == ['path', 'kind', 'symbol', 'tokens', 'exact', 'logic', 'structure', 'simhash', 'line', 'end_line'], 'original atom schema changed')
        rows = list(reader)
    require([(r['path'], r['kind'], r['symbol'], r['line'], r['end_line']) for r in rows] ==
            [('fixture.c', 'METHOD', 'sum_fixture(2)', '1', '1'),
             ('fixture.c', 'METHOD', 'twice_fixture(1)', '2', '2')], 'actual LSP symbol and source ranges missing')


def groovy(value):
    require(not any(ord(c) < 32 for c in str(value)), 'control in build property')
    return "'" + str(value).replace('\\', '\\\\').replace("'", "\\'") + "'"


def build_fixture(root, engine, providers, java, profile, command, gradle):
    (root / 'settings.gradle').write_text("pluginManagement { includeBuild(providers.gradleProperty('bridgeDir').get()) }\nrootProject.name='m3-post385-lsp'\n", encoding='utf-8')
    build = ["plugins { id 'io.synexia.m3.quality' }", "def pinnedEngineSha = providers.gradleProperty('engineSha')", "tasks.named('m3CodeClustering') {",
             " engineJar.set(layout.projectDirectory.file('vendor/engine.jar'))",
             " engineSha256.set(pinnedEngineSha)",
             " javaExecutable.set(" + groovy(java) + ")", " minTokens.set(12)", " radius.set(3)",
             " fileThreshold.set(0.5d)", " lspTimeoutSeconds.set(20)",
             " lspProfiles.set(" + groovy(profile) + ")"]
    for p in providers:
        build += [" providerJars.from(layout.projectDirectory.file(" + groovy('vendor/' + p.name) + "))",
                  " providerJarSha256.put(" + groovy(p.name) + ", " + groovy(sha(p)) + ")"]
    if profile:
        build.append(" lspProperties.put('clustering.lsp.cdt.command', " + groovy(command) + ")")
    build += ['}', '']
    (root / 'build.gradle').write_text('\n'.join(build), encoding='utf-8')
    return [gradle / 'gradlew', '--no-daemon', '--no-build-cache', '--console=plain', '--stacktrace',
            '-p', root, '-PbridgeDir=' + str(gradle / 'm3/quality-bridge')]


def qualify(ns):
    work = ns.work.resolve(); work.mkdir()
    engine = ns.engine.resolve(); providers = sorted([p.resolve() for p in ns.provider], key=lambda p:p.name)
    require(engine.is_file() and len(providers) >= 4 and len({p.name for p in providers}) == len(providers), 'explicit original artifacts required')
    require(all(p.is_file() for p in providers), 'missing provider JAR')
    java = Path(shutil.which('java')).resolve(strict=True)
    clangd = Path(ns.clangd or shutil.which('clangd')).resolve(strict=True)
    failure = Path('/usr/bin/false').resolve(strict=True)  # harmless immediate process exit, not a fake LSP implementation
    require(all(p.is_file() and os.access(p, os.X_OK) and '"' not in str(p) for p in (java, clangd, failure)), 'invalid host executable')
    env = {k:v for k,v in os.environ.items() if not k.upper().startswith('CLUSTERING_LSP_') and k.upper() not in ('JAVA_TOOL_OPTIONS', 'JDK_JAVA_OPTIONS', '_JAVA_OPTIONS', 'CLASSPATH', 'GRADLE_OPTS')}
    env['JAVA_HOME'] = str(java.parent.parent); env['GRADLE_USER_HOME'] = str(work / 'gradle-home')
    original_pins = {str(p):sha(p) for p in (engine,*providers)}
    receipt = {'status':'HOLD','scope':'original direct CLI + exact Gradle pin/argv owner' if ns.gradle is None else 'original direct CLI + exact Gradle pin/argv owner + actual Gradle tasks',
               'original_artifacts_sha256':original_pins,'clangd_sha256':sha(clangd),'java_sha256':sha(java),'cases':{},'actual_gradle':'NOT_RUN'}
    try:
        run([clangd,'--version'],work,work/'clangd-version.log',env)
        lexical = None
        for mode, server in [('disabled',None),('live',clangd),('failed-init',failure)]:
            root = work / mode; root.mkdir(); (root/'src').mkdir(); (root/'src/fixture.c').write_bytes(FIXTURE)
            vendor=root/'vendor';vendor.mkdir(); local_engine=vendor/'engine.jar';shutil.copyfile(engine,local_engine)
            local_providers=[]
            for p in providers:
                target=vendor/p.name;require(target != local_engine,'provider/engine filename conflict');shutil.copyfile(p,target);local_providers.append(target)
                require(sha(target)==original_pins[str(p)],'copied provider drift')
            ep=sha(local_engine);require(ep==original_pins[str(engine)],'copied engine drift')
            profile='cdt' if server else ''; quoted='"'+str(server)+'"' if server else ''
            args=['-Dfile.encoding=UTF-8','-Dclustering.minTokens=12','-Dclustering.radius=3','-Dclustering.fileThreshold=0.5',
                  '-Dclustering.lsp.profiles='+profile,'-Dclustering.lsp.servers=','-Dclustering.lsp.timeoutSeconds=20']
            if server:args.append('-Dclustering.lsp.cdt.command='+quoted)
            direct=root/'direct'; witness=root/'witness'; target=root/'build/reports/m3/code-clustering'
            log=run([java,*args,'-cp',os.pathsep.join(map(str,[local_engine,*local_providers])),MAIN,'cluster',direct,root/'src'],root,work/(mode+'-direct.log'),env)
            receipts(log,mode,str(server or '')); expected=reports(direct)
            if mode=='disabled':lexical=expected
            elif mode=='live':positive_atoms(direct)
            else:require(lexical==expected,'failed initialization must retain original lexical fallback bytes')
            wargs=[java,'-cp',ns.witness.resolve(),WITNESS,java,local_engine,ep,root,witness,profile,quoted]
            for p in local_providers:wargs.extend([p,sha(p)])
            # Wrong engine or provider digests must fail before a child CLI can publish any reports.
            wrong_engine=list(wargs);wrong_engine[6]='0'*64
            run(wrong_engine,root,work/(mode+'-witness-wrong-engine.log'),env,'M3 polyglot engine SHA-256 mismatch')
            require(not witness.exists(),'wrong engine pin published reports')
            wrong_provider=list(wargs);wrong_provider[-1]='0'*64
            run(wrong_provider,root,work/(mode+'-witness-wrong-provider.log'),env,'M3 polyglot engine SHA-256 mismatch')
            require(not witness.exists(),'wrong provider pin published reports')
            log=run(wargs,root,work/(mode+'-witness.log'),env)
            require('M3_CLUSTERING_EXACT_ARGV_WITNESS_PASS' in log,'standalone receiver witness missing');receipts(log,mode,str(server or ''));reports(witness,expected)
            for n in REPORTS:require((witness/n).read_bytes()==(direct/n).read_bytes(),'byte parity: '+n)
            if mode=='live':positive_atoms(witness)
            if ns.gradle:
                g=build_fixture(root,local_engine,local_providers,java,profile,quoted,ns.gradle.resolve())
                # A real pinned adapter, not a fabricated task, must refuse incorrect engine bytes before publication.
                run([*g,'-PengineSha='+'0'*64,'m3CodeClustering'],root,work/(mode+'-wrong-pin.log'),env,'M3 polyglot engine SHA-256 mismatch')
                assert_no_published_reports(target)
                command=[*g,'-PengineSha='+ep,'--configuration-cache','--configuration-cache-problems=fail','m3CodeClustering']
                first=run(command,root,work/(mode+'-gradle.log'),env);task_receipt(first);receipts(first,mode,str(server or ''));reports(target,expected)
                shutil.copytree(target,root/'accepted-gradle');shutil.rmtree(target)
                again=run(command,root,work/(mode+'-gradle-replay.log'),env)
                require('Reusing configuration cache.' in again or 'Configuration cache entry reused.' in again,'native configuration-cache reuse missing')
                task_receipt(again);receipts(again,mode,str(server or ''));reports(target,expected)
                for n in REPORTS:require((target/n).read_bytes()==(direct/n).read_bytes()==(root/'accepted-gradle'/n).read_bytes(),'native fresh report byte parity: '+n)
            require((root/'src/fixture.c').read_bytes()==FIXTURE,'source fixture changed')
            receipt['cases'][mode]={'report_sha256':expected,'lsp_outcome':'actual-clangd' if mode=='live' else ('explicit-original-fallback' if mode=='failed-init' else 'disabled'),'standalone_owner':'PASS','wrong_engine_pin':'REFUSED','wrong_provider_pin':'REFUSED','actual_gradle':'PASS' if ns.gradle else 'NOT_RUN'}
        require(all(sha(Path(p))==h for p,h in original_pins.items()),'original artifact drift')
        receipt['actual_gradle']='PASS' if ns.gradle else 'NOT_RUN'
        receipt['status']='PASS_BOUNDED_NATIVE_CROSS_FORK' if ns.gradle else 'PASS_STANDALONE_OWNER_ONLY'
    except Exception as exc:
        receipt['blocker']=str(exc);raise
    finally:
        (work/'receipt.json').write_text(json.dumps(receipt,indent=2,sort_keys=True)+'\n',encoding='utf-8')


def fixture_contract_tests():
    import tempfile
    import unittest

    class FixtureContract(unittest.TestCase):
        def test_native_double_literal(self):
            with tempfile.TemporaryDirectory() as temp:
                root = Path(temp)
                build_fixture(root, root/'engine.jar', [], '/jdk 21/java', 'cdt', '/tools/clangd', root)
                generated = (root/'build.gradle').read_text(encoding='utf-8')
                self.assertIn(' fileThreshold.set(0.5d)\n', generated)
                self.assertNotIn('fileThreshold.set(0.5)', generated)
                self.assertIn("javaExecutable.set('/jdk 21/java')", generated)

        def test_absent_and_empty_are_not_publication(self):
            with tempfile.TemporaryDirectory() as temp:
                target = Path(temp)/'reports'
                assert_no_published_reports(target)
                target.mkdir()
                assert_no_published_reports(target)

        def test_nonempty_directory_refused(self):
            with tempfile.TemporaryDirectory() as temp:
                target = Path(temp)/'reports'; target.mkdir()
                for name in REPORTS:
                    with self.subTest(name=name):
                        report = target/name
                        report.write_bytes(b'published')
                        with self.assertRaisesRegex(RuntimeError, 'incorrect engine pin published reports'):
                            assert_no_published_reports(target)
                        report.unlink()
                (target/'unexpected').mkdir()
                with self.assertRaisesRegex(RuntimeError, 'incorrect engine pin published reports'):
                    assert_no_published_reports(target)

        def test_regular_file_refused(self):
            with tempfile.TemporaryDirectory() as temp:
                target = Path(temp)/'reports'; target.write_bytes(b'')
                with self.assertRaisesRegex(RuntimeError, 'incorrect engine pin published reports'):
                    assert_no_published_reports(target)

        def test_symlink_and_dangling_alias_refused(self):
            with tempfile.TemporaryDirectory() as temp:
                root = Path(temp); real = root/'real'; real.mkdir()
                target = root/'reports'
                for destination in (real, root/'missing'):
                    target.symlink_to(destination, target_is_directory=True)
                    with self.assertRaisesRegex(RuntimeError, 'incorrect engine pin published reports'):
                        assert_no_published_reports(target)
                    target.unlink()

    result = unittest.TextTestRunner(verbosity=2).run(unittest.defaultTestLoader.loadTestsFromTestCase(FixtureContract))
    require(result.wasSuccessful(), 'native fixture contract self-test failed')


if __name__=='__main__':
    import sys
    if sys.argv[1:] == ['--self-test']:
        fixture_contract_tests()
        raise SystemExit(0)
    p=argparse.ArgumentParser(description=__doc__)
    p.add_argument('--engine',type=Path,required=True);p.add_argument('--provider',type=Path,action='append',required=True)
    p.add_argument('--witness',type=Path,required=True);p.add_argument('--work',type=Path,required=True)
    p.add_argument('--clangd');p.add_argument('--gradle',type=Path)
    ns = p.parse_args()
    if ns.gradle is not None:
        fixture_contract_tests()
    qualify(ns)
