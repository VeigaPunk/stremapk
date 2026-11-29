#!/usr/bin/env python3
"""Collect *source*, not runtime JARs/npm store/Gradle caches, for a release archive."""
from concurrent.futures import ThreadPoolExecutor
from hashlib import file_digest
from pathlib import Path, PurePosixPath
from tempfile import NamedTemporaryFile
from urllib.request import urlopen
from zipfile import ZipFile
import shutil
import sys
import tarfile


def permitted(name):
    p = PurePosixPath(name)
    excluded = {'.git', 'node_modules', '__pycache__', '__tests__', 'fixtures', 'testdata', 'test-data', 'test', 'tests', 'fuzz', 'example', 'examples', 'doc', 'docs', 'demos', 'demo', 'storybook'}
    binaries = {'.apk', '.aab', '.jks', '.keystore', '.pem', '.der', '.key', '.p12', '.pfx', '.class', '.pyc', '.wasm', '.a', '.o', '.obj', '.so', '.dll', '.dylib', '.exe', '.jar', '.aar', '.zip', '.gz', '.xz', '.bz2', '.tgz', '.7z', '.mp4', '.webm', '.mp3', '.mkv', '.bin'}
    return not (p.is_absolute() or '..' in p.parts or excluded.intersection(p.parts) or p.suffix.lower() in binaries)


def digest(path):
    with path.open('rb') as f:
        return file_digest(f, 'sha256').hexdigest()


def collect(row):
    expected, name, url = row.split('\t')
    file = cache / name
    if not file.is_file() or digest(file) != expected:
        file.parent.mkdir(parents=True, exist_ok=True)
        with NamedTemporaryFile(dir=file.parent, delete=False) as tmp:
            partial = Path(tmp.name)
            try:
                with urlopen(url, timeout=120) as response:
                    shutil.copyfileobj(response, tmp, 1 << 20)
                tmp.close()
                if digest(partial) != expected:
                    raise ValueError(f'Checksum mismatch: {name}')
                partial.replace(file)
            finally:
                partial.unlink(missing_ok=True)
    dest = out / (name + '.src')
    if name.endswith(('.jar', '.aar')):
        with ZipFile(file) as archive:
            for member in archive.infolist():
                if not member.is_dir() and permitted(member.filename):
                    archive.extract(member, dest)
    else:
        with tarfile.open(file) as archive:
            def select(member, directory):
                if name.startswith('upstream/google-material-design-icons-'):
                    parts = PurePosixPath(member.name).parts[1:]
                    if parts and not (parts[0] in {'LICENSE', 'README.md'} or '/'.join(parts).startswith(('src/navigation/arrow_back/', 'src/av/subtitles/', 'src/av/play_arrow/', 'src/av/replay/', 'src/av/pause/'))):
                        return None
                if permitted(member.name) and (member.isdir() or member.isfile() or member.issym() or member.islnk()):
                    safe = tarfile.data_filter(member, directory)
                    if safe is not None and (not safe.linkname or permitted(safe.linkname)):
                        return safe
                return None
            archive.extractall(dest, filter=select)


if __name__ == '__main__':
    manifest, cache, out = map(Path, sys.argv[1:]); rows = manifest.read_text().splitlines()
    with ThreadPoolExecutor(max_workers=6) as pool:
        list(pool.map(collect, rows))
    print(f'{len(rows)} checksum-verified source inputs')
