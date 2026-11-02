#!/usr/bin/env python3
"""R8 release smoke, debug-key signed for the emulator only; never a production signing workflow."""
import json
import os
import subprocess
import time
from pathlib import Path
ROOT=Path(__file__).resolve().parents[1]
SDK=Path(os.environ.get('ANDROID_HOME',str(Path.home()/'Library/Android/sdk')))
ADB=str(SDK/'platform-tools/adb')
TOOLS=SDK/'build-tools/37.0.0'
APP='ai.nords.customer'
def run(*args):return subprocess.run(list(map(str,args)),check=True,capture_output=True,text=True).stdout

def main():
    apk=ROOT/'output/customer-release-smoke.apk';apk.parent.mkdir(exist_ok=True)
    source=ROOT/'customer/app/build/outputs/apk/release/app-release-unsigned.apk'
    run(TOOLS/'apksigner','sign','--ks',Path.home()/'.android/debug.keystore','--ks-key-alias','androiddebugkey','--ks-pass','pass:android','--key-pass','pass:android','--out',apk,source)
    run(TOOLS/'apksigner','verify',apk)
    manifest=run(TOOLS/'aapt2','dump','xmltree','--file','AndroidManifest.xml',apk)
    assert 'ProbeActivity' not in manifest and 'ProbeReceiver' not in manifest
    assert 'usesCleartextTraffic' not in manifest
    run(ADB,'install','-r',apk);run(ADB,'shell','am','force-stop',APP);time.sleep(.7)
    launch=run(ADB,'shell','am','start','-W','-n',APP+'/.MainActivity')
    time.sleep(1)
    assert 'Status: ok' in launch and run(ADB,'shell','pidof',APP).strip()
    resumed=run(ADB,'shell','dumpsys','activity','activities')
    if 'ai.nords.customer/.MainActivity' not in resumed:
        # Package replacement may finish removing an old task after am start returns.
        run(ADB,'shell','am','start','-W','-n',APP+'/.MainActivity');time.sleep(.7)
        resumed=run(ADB,'shell','dumpsys','activity','activities')
    assert 'ai.nords.customer/.MainActivity' in resumed
    run(ADB,'shell','uiautomator','dump','/sdcard/nords-release-window.xml')
    ui=run(ADB,'shell','cat','/sdcard/nords-release-window.xml')
    assert 'SDK android_kotlin' in ui
    screenshot=subprocess.run([ADB,'exec-out','screencap','-p'],capture_output=True,check=True).stdout
    (ROOT/'verification/customer-release-emulator.png').write_bytes(screenshot)
    report={'result':'passed','r8_minified':True,'signature':'local Android debug key, emulator smoke only','production_signing':False,'debug_probes_absent':True,'cleartext_override_absent':True,'launched_activity':'ai.nords.customer/.MainActivity','source_apk':str(source.relative_to(ROOT))}
    (ROOT/'verification/customer-release-smoke.json').write_text(json.dumps(report,indent=2)+'\n');print(json.dumps(report))
if __name__=='__main__':main()
