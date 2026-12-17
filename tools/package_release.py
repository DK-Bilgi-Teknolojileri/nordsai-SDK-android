#!/usr/bin/env python3
"""Package built outputs with per-file checksums. Never includes keys, local.properties, DBs or debug signing material."""
import hashlib
import json
import shutil
import zipfile
from pathlib import Path
ROOT=Path(__file__).resolve().parents[1]
VERSION='0.1.0-alpha.2'
NAME=f'nordsai-android-sdk-{VERSION}'
SOURCE_EXCLUDES=('__pycache__','*.pyc','build','.gradle','.kotlin','local.properties',
                 'gradle-daemon-jvm.properties','*.asc','*.gpg','*.pgp','*.kbx','*.jks','*.keystore','.env','.env.*')

def main():
    stage=ROOT/'output'/NAME
    if stage.exists():shutil.rmtree(stage)
    stage.mkdir(parents=True)
    for name in ('README.md','CHANGELOG.md','NOTICE'):
        shutil.copy2(ROOT/name,stage/name)
    for name in ('docs','contracts','privacy','verification','tools','gradle'):
        shutil.copytree(ROOT/name,stage/name,ignore=shutil.ignore_patterns(*SOURCE_EXCLUDES))
    # Only the public metadata template belongs in a customer distribution.
    (stage/'publishing').mkdir()
    shutil.copy2(ROOT/'publishing/central.json.example',stage/'publishing/central.json.example')
    for name in ('sdk','sample','customer'):
        shutil.copytree(ROOT/name,stage/name,ignore=shutil.ignore_patterns(*SOURCE_EXCLUDES))
    for name in ('settings.gradle.kts','build.gradle.kts','gradle.properties','gradlew','gradlew.bat','.gitignore','.gitattributes'):
        shutil.copy2(ROOT/name,stage/name)
    shutil.copytree(ROOT/'build/maven',stage/'maven')
    aar=ROOT/f'build/maven/ai/nords/nordsai-android/{VERSION}/nordsai-android-{VERSION}.aar'
    sources=aar.with_name(f'nordsai-android-{VERSION}-sources.jar')
    shutil.copy2(aar,stage/aar.name);shutil.copy2(sources,stage/sources.name)
    shutil.copy2(ROOT/'sample/build/outputs/apk/debug/sample-debug.apk',stage/'nordsai-demo-debug.apk')
    shutil.copy2(ROOT/'customer/app/build/outputs/apk/debug/app-debug.apk',stage/'nordsai-customer-debug.apk')
    if (ROOT/'verification/customer-release-smoke.json').exists():
        shutil.copy2(ROOT/'output/customer-release-smoke.apk',stage/'nordsai-customer-release-smoke.apk')
    checks={str(p.relative_to(stage)):hashlib.sha256(p.read_bytes()).hexdigest() for p in sorted(stage.rglob('*')) if p.is_file()}
    (stage/'SHA256SUMS').write_text(''.join(f'{h}  {p}\n' for p,h in checks.items()))
    releases=ROOT/'releases';releases.mkdir(exist_ok=True)
    archive=releases/(NAME+'.zip')
    with zipfile.ZipFile(archive,'w',zipfile.ZIP_DEFLATED) as z:
        for p in sorted(stage.rglob('*')):
            if p.is_file():z.write(p,NAME+'/'+str(p.relative_to(stage)))
    archive.with_suffix('.zip.sha256').write_text(hashlib.sha256(archive.read_bytes()).hexdigest()+'  '+archive.name+'\n')
    shutil.copy2(aar,releases/aar.name);shutil.copy2(sources,releases/sources.name)
    # Verify both the ZIP container and every member against the exact staged checksum manifest.
    with zipfile.ZipFile(archive) as z:
        assert z.testzip() is None
        for p,h in checks.items():assert hashlib.sha256(z.read(NAME+'/'+p)).hexdigest()==h
        assert not any('/local.properties' in p or p.endswith('.sqlite') or p.endswith('.jks') for p in z.namelist())
    report={'archive':archive.name,'sha256':hashlib.sha256(archive.read_bytes()).hexdigest(),'files':len(checks)+1,'bytes':archive.stat().st_size,'aar_sha256':hashlib.sha256(aar.read_bytes()).hexdigest(),'verified':True}
    (releases/'package-verification.json').write_text(json.dumps(report,indent=2)+'\n');print(json.dumps(report))
if __name__=='__main__':main()
