"""Fetch only checksum-pinned files. Test libraries are never packaged into the APK."""
import concurrent.futures as futures
import hashlib
from pathlib import Path
import subprocess
import sys
import zipfile

test = len(sys.argv)>1 and sys.argv[1]=='test'
cache = Path('.cache/robo' if test else '.cache')
lib = Path('build/testlibs' if test else 'build/libs')
native = Path('build/native/lib/arm64-v8a')
for path in (cache,lib,native): path.mkdir(exist_ok=True,parents=True)
def get(row):
    digest,url=row.split()
    target=cache/url.rsplit('/',1)[1]
    if not target.exists():
        tmp=target.with_suffix('.part')
        subprocess.run(['curl','--proto','=https','--proto-redir','=https','-fsSL','--retry','3','--max-time','210','-o',str(tmp),url],check=True)
        if hashlib.sha256(tmp.read_bytes()).hexdigest()!=digest:raise ValueError('Hash mismatch: '+target.name)
        tmp.replace(target)
    with target.open('rb') as f:
        if hashlib.file_digest(f,'sha256').hexdigest()!=digest:raise ValueError('Unverified cache: '+target.name)
    if target.suffix=='.jar':
        dest=Path("build/annotations.jar") if not test and target.name.startswith('kotlin-stdlib') else lib/target.name
        if dest.exists():dest.unlink()
        dest.hardlink_to(target)
    else:
        with zipfile.ZipFile(target) as aar:
            (lib/(target.stem+'.jar')).write_bytes(aar.read('classes.jar'))
            if not test:
                for name in ('libspake2.so','libconscrypt_jni.so'):
                    member='jni/arm64-v8a/'+name
                    if member in aar.namelist():(native/name).write_bytes(aar.read(member))
lock=Path('tests/dependencies.lock' if test else 'dependencies.lock')
with futures.ThreadPoolExecutor(max_workers=6) as pool:
    print(len(list(pool.map(get,lock.read_text().splitlines()))),'verified dependencies')
