#!/usr/bin/env python3
"""Unpack the distribution, build its independent Maven consumer, and compare the exact AAR bytes."""
import hashlib
import json
import os
import shutil
import subprocess
import zipfile
from pathlib import Path
ROOT=Path(__file__).resolve().parents[1]
NAME='nordsai-android-sdk-0.1.0-alpha.2'

def main():
    destination=ROOT/'output/release-install-check'
    if destination.exists():shutil.rmtree(destination)
    with zipfile.ZipFile(ROOT/'releases'/(NAME+'.zip')) as z:
        assert z.testzip() is None
        z.extractall(destination)
    release=destination/NAME
    for line in (release/'SHA256SUMS').read_text().splitlines():
        digest,path=line.split('  ',1)
        assert hashlib.sha256((release/path).read_bytes()).hexdigest()==digest
    aar=release/'maven/ai/nords/nordsai-android/0.1.0-alpha.2/nordsai-android-0.1.0-alpha.2.aar'
    actual=hashlib.sha256(aar.read_bytes()).hexdigest()
    assert actual==hashlib.sha256((ROOT/'releases'/aar.name).read_bytes()).hexdigest()
    build=(release/'customer/app/build.gradle.kts').read_text()
    assert 'implementation("ai.nords:nordsai-android:0.1.0-alpha.2")' in build and 'project(":sdk")' not in build
    env=os.environ.copy();env.setdefault('ANDROID_HOME',str(Path.home()/'Library/Android/sdk'))
    result=subprocess.run([str(ROOT/'gradlew'),'-p',str(release/'customer'),':app:assembleDebug','--console=plain'],cwd=ROOT,env=env,capture_output=True,text=True)
    (ROOT/'verification/zip-consumer-build.log').write_text(result.stdout+result.stderr)
    assert result.returncode==0,result.stdout+result.stderr
    report={'result':'passed','source':'extracted release/customer','repository':'extracted release/maven','dependency':'ai.nords:nordsai-android:0.1.0-alpha.2','source_project_dependency':False,'aar_sha256':actual,'manifest_checksums_verified':True,'debug_apk_built':True}
    (ROOT/'verification/zip-consumer.json').write_text(json.dumps(report,indent=2)+'\n');print(json.dumps(report))
if __name__=='__main__':main()
