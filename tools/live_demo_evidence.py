#!/usr/bin/env python3
"""Register the real demo application's SDK-generated consent using the local fixture host identity.
No analytics events are submitted by this helper; those are sent by the Android application.
"""
import hashlib
import json
import os
import sqlite3
import subprocess
import tempfile
import urllib.request
from pathlib import Path
ROOT=Path(__file__).resolve().parents[1]
ADB=Path(os.environ.get('ANDROID_HOME',str(Path.home()/'Library/Android/sdk')))/'platform-tools/adb'
APP='ai.nords.sample'
SCOPE=hashlib.sha256(b'test-app|development').hexdigest()

def read(path,required=True):
    r=subprocess.run([str(ADB),'exec-out','run-as',APP,'cat',path],capture_output=True)
    if r.returncode:
        if required:raise RuntimeError(r.stderr.decode())
        return None
    return r.stdout

def main():
    stored=json.loads(read(f'no_backup/nordsai-preferences/{SCOPE}.json'))
    payload=stored['payload'];assert hashlib.sha256(payload.encode()).hexdigest()==stored['sha256']
    decision=json.loads(payload)
    with tempfile.TemporaryDirectory() as directory:
        db=Path(directory)/'telemetry.sqlite'
        for suffix in ('','-wal'):
            data=read(f'no_backup/nordsai/{SCOPE}/telemetry.sqlite'+suffix,required=not suffix)
            if data is not None:Path(str(db)+suffix).write_bytes(data)
        with sqlite3.connect(db) as connection:
            identity=connection.execute("SELECT value FROM metadata WHERE key='identity'").fetchone()[0]
    evidence={'evidence_version':1,'decision':decision,'installation_id':identity,'supersedes_decision_id':None,'previous_installation_id':None}
    req=urllib.request.Request('http://127.0.0.1:8765/v1/privacy-decisions',data=json.dumps(evidence).encode(),headers={'Content-Type':'application/json','Authorization':'Bearer fixture-subject'})
    with urllib.request.urlopen(req,timeout=10) as response:ack=json.load(response)
    report={'source':'Actual SDK decision and installation read from ai.nords.sample app-private storage','evidence':evidence,'ack':ack,'analytics_events_sent_by_helper':0}
    (ROOT/'verification/live-demo/privacy-evidence.json').write_text(json.dumps(report,indent=2)+'\n')
    print(json.dumps({'installation_id':identity,'decision_id':decision['decision_id'],'evidence_ack':ack,'analytics_events_sent_by_helper':0}))
if __name__=='__main__':main()
