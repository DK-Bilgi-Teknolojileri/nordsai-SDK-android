#!/usr/bin/env python3
import json
from datetime import date
import shutil
import xml.etree.ElementTree as ET
from pathlib import Path
ROOT=Path(__file__).resolve().parents[1]
OUT=ROOT/'verification'

def suite(path, destination):
    r=ET.parse(path).getroot();shutil.copy2(path,OUT/destination)
    return {k:int(r.attrib.get(k,0)) for k in ('tests','failures','errors','skipped')}
def main():
    summary={'date':date.today().isoformat(),'sdk_version':'0.1.0-alpha.2','sdk_name':'android_kotlin','platform':'Android','environment':'local fixture + API37 arm64 emulator'}
    summary['unit']=suite(ROOT/'sdk/build/test-results/testDebugUnitTest/TEST-ai.nords.sdk.ContractTest.xml','unit-tests.xml')
    summary['android']=suite(next((ROOT/'sdk/build/outputs/androidTest-results/connected/debug').glob('TEST-*.xml')),'android-tests.xml')
    summary['customer_http']=suite(next((ROOT/'customer/app/build/outputs/androidTest-results/connected/debug').glob('TEST-*.xml')),'customer-http-tests.xml')
    for name,file in [('customer_acceptance','customer-acceptance.json'),('collector','collector-tests.json'),('contracts','contracts.json')]:summary[name]=json.loads((OUT/file).read_text())
    release=OUT/'customer-release-smoke.json'
    if release.exists():summary['customer_release']=json.loads(release.read_text())
    lint=ET.parse(ROOT/'sdk/build/reports/lint-results-release.xml').getroot()
    summary['lint']={'errors':sum(i.attrib.get('severity') in ('Error','Fatal') for i in lint.findall('issue')),'warnings':sum(i.attrib.get('severity')=='Warning' for i in lint.findall('issue')),'note':'Pinned Gradle/OkHttp/test JSON have newer available versions.'}
    assert summary['lint']['errors']==0
    shutil.copy2(ROOT/'sdk/build/reports/lint-results-release.txt',OUT/'lint-release.txt')
    for k in ('unit','android','customer_http','collector'):assert not summary[k].get('failures',0) and not summary[k].get('errors',0),k
    assert summary['customer_acceptance']['failed']==0
    zip_check=OUT/'zip-consumer.json'
    if zip_check.exists():summary['zip_consumer']=json.loads(zip_check.read_text())
    summary['limitations']=['Company production backend/panel not connected by design','No physical Android/OEM or API26 runtime acceptance','No store submission or production signing','Evidence/rights transport and provider engines belong to host/backend']
    (OUT/'summary.json').write_text(json.dumps(summary,indent=2,ensure_ascii=False)+'\n')
    print(json.dumps({k:summary[k] for k in ('unit','android','customer_http','collector','lint')}))
if __name__=='__main__':main()
