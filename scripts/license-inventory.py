#!/usr/bin/env python3
"""Regenerate the APK's dependency inventories and deduplicated upstream notices."""
import argparse
from collections import defaultdict
from hashlib import sha256
from io import BytesIO, StringIO
import json
import os
from pathlib import Path
import re
import subprocess
from tempfile import NamedTemporaryFile
import xml.etree.ElementTree as ET
from zipfile import ZipFile

ROOT = Path(__file__).resolve().parents[1]
WEB = ROOT / 'web/upstream'
OUT = ROOT / 'android/app/src/main/assets/licenses'
LEGAL = re.compile(r'^(?:licen[cs]e|copying|copyright|notice|patents|unlicense)(?:$|[._-]|notice)', re.I)
texts = defaultdict(set)


def run(args, cwd):
    return subprocess.check_output(args, cwd=cwd, text=True)


def credit(origin, name, data):
    text = data.decode('utf-8-sig').replace('\r\n', '\n').strip()
    if text:
        texts[text].add(f'{origin}: {name}')


def files(origin, base):
    found = []
    for f in sorted(base.iterdir()):
        if LEGAL.match(f.name) and f.is_file():
            credit(origin, f.name, f.read_bytes())
            found.append(f.name)
    return found


def web_inventory():
    prod = json.loads(run(['pnpm', 'licenses', 'list', '--prod', '--json'], WEB))
    packages = {Path(p).resolve(): record['license'] for group in prod.values()
                for record in group for p in record['paths']}
    sources = set()
    maps = sorted((WEB / 'build').glob('*/scripts/*.js.map'))
    if not maps:
        raise SystemExit('Build the web bundle first: source maps are needed for attribution.')
    for map_file in maps:
        for source in json.loads(map_file.read_bytes())['sources']:
            prefix = '/./node_modules/'
            if prefix not in source:
                continue
            part = source.split(prefix, 1)[1].split('?', 1)[0]
            path = WEB / 'node_modules' / part
            # Paths include pnpm's peer-context directories. Use the package owning
            # the last node_modules segment, not a nested dist/package.json.
            name = part.rsplit('node_modules/', 1)[-1].split('/')
            depth = 2 if name[0].startswith('@') else 1
            owner = path.parents[len(name) - depth - 1].resolve() if len(name) > depth else path.resolve()
            sources.add(owner)
    rows = []
    for path in packages.keys() | sources:
        pkg = json.loads((path / 'package.json').read_bytes())
        key = f"{pkg['name']}@{pkg['version']}"
        author = pkg.get('author', '')
        if isinstance(author, dict):
            author = author.get('name', '')
        notices = files(key, path)
        if pkg['name'] == 'spatial-navigation-polyfill':
            credit(key, 'implementation header', (path / pkg['main']).read_bytes().split(b'*/', 1)[0] + b'*/')
        rows.append((key, packages.get(path, pkg.get('license', 'UNKNOWN')), str(path in packages).lower(),
                     str(path in sources).lower(), author, ', '.join(notices) or 'No root license file'))
    return rows


def read_archive(origin, archive, parent=''):
    for name in sorted(archive.namelist()):
        if name.endswith('/'):
            continue
        if LEGAL.match(Path(name).name):
            credit(origin, parent + name, archive.read(name))
        elif name.endswith('.jar'):
            with ZipFile(BytesIO(archive.read(name))) as nested:
                read_archive(origin, nested, name + '!')


def gradle_inventory():
    gradle = ['./gradlew', '-q']
    if os.environ.get('STREMAPK_GRADLE_OFFLINE') == '1':
        gradle.append('--offline')
    lines = run([*gradle, '-I', str(ROOT / 'scripts/licenses.init.gradle'), ':app:releaseLicenseInputs'], ROOT / 'android').splitlines()
    cache = Path(next(l.split('\t')[1] for l in lines if l.startswith('CACHE\t')))
    def licenses(gav, seen=()):
        if gav in seen:
            return []
        matches = sorted(cache.joinpath(*gav.split(':')).glob('*/*.pom'))
        if not matches:
            return []
        pom = ET.parse(matches[0]); names = []
        for lic in pom.findall('{*}licenses/{*}license'):
            names.append(lic.findtext('{*}name') or lic.findtext('{*}url') or 'UNKNOWN')
        parent = pom.find('{*}parent')
        if not names and parent is not None:
            coord = ':'.join(parent.findtext('{*}' + key, '') for key in ('groupId','artifactId','version'))
            names = licenses(coord, (*seen, gav))
        return names
    rows = []; archives = defaultdict(list)
    for line in lines:
        if line.startswith('ARCHIVE\t'):
            _, gav, path = line.split('\t'); p = Path(path)
            archives[gav].append(p.name + ' sha256:' + sha256(p.read_bytes()).hexdigest())
            with ZipFile(p) as archive:
                read_archive(gav, archive)
    for line in lines:
        if line.startswith('POM\t'):
            gav = line.split('\t')[1]
            rows.append((gav, ' | '.join(licenses(gav)) or 'UNKNOWN: inspect POM/source',
                         '; '.join(sorted(archives[gav])) or 'metadata only'))
    return rows


def rust_inventory(core):
    manifest = str(core / 'stremio-core-web/Cargo.toml')
    target = 'wasm32-unknown-unknown'
    common = ['--manifest-path', manifest, '--locked']
    meta = json.loads(run(['cargo', 'metadata', '--format-version','1','--filter-platform',target,*common], core))
    tree = run(['cargo','tree','--target',target,'-e','normal,build','--prefix','none','--format','{p}',*common],core)
    selected = {tuple(line.split()[:2]) for line in tree.splitlines()}
    rows = []
    for p in meta['packages']:
        if (p['name'], 'v'+p['version']) not in selected:
            continue
        pkg = f"{p['name']}@{p['version']}"; base = Path(p['manifest_path']).parent
        notices = files(pkg, base)
        if not p['source'] and base.is_relative_to(core) and not notices:
            notices = files(pkg, core)
        rows.append((pkg, p['license'] or 'See source license',p['source'] or 'stremio-core workspace',
                     ', '.join(notices) or 'No root license file'))
    return rows


def publish(name, text):
    path = OUT / name
    data = text.encode('utf-8')
    if path.is_file() and path.read_bytes() == data:
        return
    stage = ROOT / 'build'
    stage.mkdir(exist_ok=True)
    with NamedTemporaryFile(dir=stage, delete=False) as f:
        tmp = Path(f.name)
        try:
            f.write(data)
            f.close()
            tmp.chmod(0o644)
            tmp.replace(path)
        finally:
            tmp.unlink(missing_ok=True)


def table(name, heading, rows):
    publish(name, '\n'.join(['\t'.join(heading), *('\t'.join(row) for row in sorted(set(rows)))])+'\n')
    print(f'{name}: {len(set(rows))} entries')


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('core', type=Path, nargs='?', default=ROOT/'build/stremio-core', help='the core source tree used by build-core.sh')
    core = parser.parse_args().core.resolve()
    if sha256((core/'Cargo.lock').read_bytes()).hexdigest() != '78ed04c4733f09d1dcbf5b6432038e9393408a076adf15badaa7a28d3b4e1b1f':
        raise SystemExit('Incorrect core lockfile. See docs/licensing.md for the pinned revision.')
    web = web_inventory(); gradle = gradle_inventory(); rust = rust_inventory(core)
    table('web-inventory.txt', ('package','declared','production graph','in JS sourcemap','package author','notices'), web)
    table('gradle-inventory.txt', ('releaseRuntimeClasspath','POM license','resolved artifact'), gradle)
    table('wasm-inventory.txt', ('normal/build candidate','crate license','source','notices'), rust)
    with StringIO() as out:
        for text, owners in sorted(texts.items(), key=lambda pair: sorted(pair[1])):
            print('\n'.join(sorted(owners)), '\n\n'+text+'\n', '-'*72, sep='\n', file=out)
        publish('dependency-notices.txt', out.getvalue())
