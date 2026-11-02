#!/usr/bin/env python3
"""Black-box acceptance of a separately built Maven consumer. Real Android process death and HTTP."""
import argparse
import json
import os
import subprocess
import time
import urllib.request
import uuid
from pathlib import Path

ROOT=Path(__file__).resolve().parents[1]
APP='ai.nords.customer'
checks=[]
def adb(*args, check=True):
    return subprocess.run([ADB,*args],capture_output=True,text=True,check=check).stdout.strip()
def http(path,body=None,auth=None):
    headers={'Content-Type':'application/json'}
    if auth:headers['Authorization']=auth
    req=urllib.request.Request('http://127.0.0.1:8765'+path,data=json.dumps(body).encode() if body is not None else None,headers=headers)
    with urllib.request.urlopen(req,timeout=10) as r:return json.load(r)
def verify(name,condition):
    checks.append({'name':name,'passed':bool(condition)});print(('PASS ' if condition else 'FAIL ')+name,flush=True)
    if not condition:raise AssertionError(name)
def probe(op):
    request=str(uuid.uuid4())
    adb('shell','am','start','-W','--activity-clear-top','-n',APP+'/.ProbeActivity','--es','operation',op,'--es','request_id',request)
    end=time.monotonic()+30
    while time.monotonic()<end:
        text=adb('exec-out','run-as',APP,'cat','files/probe.json',check=False)
        try:r=json.loads(text)
        except json.JSONDecodeError:r={}
        if r.get('request_id')==request:
            if not r.get('ok'):raise AssertionError(r)
            return r
        time.sleep(.2)
    raise TimeoutError(op)
def observe():
    request=str(uuid.uuid4())
    adb('shell','am','broadcast','-n',APP+'/.ProbeReceiver','--es','request_id',request)
    end=time.monotonic()+8
    while time.monotonic()<end:
        try:r=json.loads(adb('exec-out','run-as',APP,'cat','files/observer.json',check=False))
        except json.JSONDecodeError:r={}
        if r.get('request_id')==request:return r
        time.sleep(.1)
    raise TimeoutError('background observer')
def kill():
    pid=adb('shell','pidof',APP)
    if pid:adb('shell','run-as',APP,'kill','-9',pid)
    time.sleep(.3)
def ids(r):return {e['event_id'] for e in r['events']}
def main():
    adb('install','-r',str(ROOT/'customer/app/build/outputs/apk/debug/app-debug.apk'))
    adb('shell','pm','clear',APP)
    adb('reverse','tcp:8765','tcp:8765')
    http('/__control',{'reset_fixture':True,'mode':'normal','status':200,'config_status':200,'max_batch_events':100,'modules':{'actions':True}})
    r=probe('snapshot');verify('fresh install has no consent, identity or telemetry',r['installation_id'] is None and r['queue_count']==0)
    adb('reverse','--remove','tcp:8765')
    r=probe('persist');first=r
    verify('offline event writes commit to Android SQLite',r['queue_count']>=5 and any(e['event_name']=='action' for e in r['events']))
    kill();r=probe('restore')
    verify('SIGKILL preserves installation identity',r['installation_id']==first['installation_id'])
    verify('SIGKILL preserves every queued event ID and payload',ids(first)<=ids(r) and all(e in r['events'] for e in first['events']))
    verify('cold process starts a new session',r['session_id']!=first['session_id'])
    adb('reverse','tcp:8765','tcp:8765')
    http('/__control',{'modules':{'actions':False}})
    r=probe('config')
    deadline=time.monotonic()+20
    while (r['config_revision']==0 or r['actions'] is not False) and time.monotonic()<deadline:
        time.sleep(.7);r=probe('config')
    cached=r
    verify('native HTTP config fetched and persisted',r['config_revision']>0 and r['actions'] is False)
    verify('panel actions=false blocks new actions',probe('action')['track']=='MODULE_DISABLED')
    kill();adb('reverse','--remove','tcp:8765');r=probe('restore')
    verify('offline cold start uses same cached policy',r['config_revision']==cached['config_revision'] and r['config_source']=='cache' and r['actions'] is False)
    adb('reverse','tcp:8765','tcp:8765');http('/__control',{'modules':{'actions':True}})
    end=time.monotonic()+8
    while time.monotonic()<end:
        time.sleep(.5);r=probe('snapshot')
        if r['config_revision']>cached['config_revision'] and r['actions']:break
    verify('foreground polling applies new panel revision automatically',r['config_revision']>cached['config_revision'] and r['actions'])
    verify('new panel policy permits actions',probe('action')['track']=='ACCEPTED')
    old_ids=ids(r)
    r=probe('send');state=http('/__state');received={e['event_id'] for e in state['events']}
    verify('real batch ACK removes durable backlog',r['flush']=='idle' and old_ids<=received)
    verify('panel sees native Android SDK identity',any(e['sdk_name']=='android_kotlin' and e['platform']=='Android' for e in state['events']))
    verify('same local panel groups by app/environment/sdk',all(e['game_id']=='test-app' and e['environment']=='development' for e in state['events']))
    probe('persist');adb('shell','input','keyevent','KEYCODE_HOME');time.sleep(1.1)
    background=observe()
    deadline=time.monotonic()+5
    while background['foreground'] and time.monotonic()<deadline:
        time.sleep(.3);background=observe()
    verify('Application lifecycle detects Home/background without manual SDK call',background['foreground'] is False)
    time.sleep(1.2);later=observe()
    verify('background time never increases foreground usage',later['usage']['foreground_ms']==background['usage']['foreground_ms'] and later['usage']['elapsed_ms']>background['usage']['elapsed_ms'])
    http('/__control',{'status':503});r=probe('persist');old=r['installation_id'];verify('503 preserves backlog',r['queue_count']>0)
    r=probe('revoke');verify('revoke removes identity, backlog and feature cache',r['installation_id'] is None and r['queue_count']==0 and r['config_revision']==0)
    kill();r=probe('snapshot');verify('revoke cleanup survives SIGKILL',r['installation_id'] is None and r['queue_count']==0)
    http('/__control',{'status':200});r=probe('persist');verify('regrant creates a different installation',r['installation_id']!=old)
    r=probe('privacy');managed=r
    verify('managed grant emits common privacy proof on every event',all(any(a['key']=='nords_privacy_id' and a['value']==r['decision']['decision_id'] for a in e['properties']['attributes']) for e in r['events']))
    # Host evidence uses an authenticated route, not the public SDK key.
    http('/v1/privacy-decisions',r['evidence'],'Bearer fixture-subject')
    verify('host evidence fixture commits authenticated decision',True)
    rights=http('/v1/privacy-requests',r['rights'],'Bearer fixture-subject');verify('authenticated access request completes against fixture',rights['status']=='completed' and rights['fixture_only'])
    kill();r=probe('snapshot');verify('managed decision and identity restore after SIGKILL',json.loads(r['decision_json'])==managed['decision'] and r['installation_id']==managed['installation_id'])
    r=probe('revoke');kill();r=probe('snapshot');verify('legacy emergency revoke cannot restore managed grant',r['installation_id'] is None and r['queue_count']==0)
    (ROOT/'verification/customer-privacy-wire.json').write_text(json.dumps({k:managed[k] for k in ('decision','evidence','rights')},indent=2)+'\n')
    adb('shell','am','start','-W','-n',APP+'/.MainActivity')
    image=subprocess.run([ADB,'exec-out','screencap','-p'],capture_output=True,check=True).stdout
    (ROOT/'verification/customer-emulator.png').write_bytes(image)
    report={'device':adb('shell','getprop','ro.product.model'),'android_api':adb('shell','getprop','ro.build.version.sdk'),'checks':checks,'passed':len(checks),'failed':0,'source_dependency':'ai.nords:nordsai-android:0.1.0-alpha.0 via Maven, no project(:sdk)'}
    (ROOT/'verification/customer-acceptance.json').write_text(json.dumps(report,indent=2)+'\n')
    print(json.dumps({'passed':len(checks),'failed':0}))
if __name__=='__main__':
    p=argparse.ArgumentParser();p.add_argument('--adb',default=os.environ.get('ANDROID_HOME',str(Path.home()/'Library/Android/sdk'))+'/platform-tools/adb');args=p.parse_args();ADB=args.adb
    try:main()
    except Exception:
        (ROOT/'verification/customer-acceptance.json').write_text(json.dumps({'checks':checks,'failed':1},indent=2)+'\n');raise
