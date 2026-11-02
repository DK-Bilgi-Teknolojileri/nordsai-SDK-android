#!/usr/bin/env python3
import json
from pathlib import Path
from jsonschema import Draft202012Validator, FormatChecker
from collector import ROOT, validate_semantics, PRIVACY_VALIDATORS

def main():
    checked=[]
    for path in list((ROOT/'contracts').glob('*.schema.json'))+list((ROOT/'privacy').glob('*.schema.json')):
        Draft202012Validator.check_schema(json.loads(path.read_text()));checked.append(str(path.relative_to(ROOT)))
    batch=json.loads((ROOT/'contracts/examples/batch-kotlin.json').read_text())
    Draft202012Validator(json.loads((ROOT/'contracts/batch.schema.json').read_text()),format_checker=FormatChecker()).validate(batch)
    for e in batch['events']:validate_semantics(e)
    assert len({e['event_name'] for e in batch['events']})==18
    wire=json.loads((ROOT/'verification/customer-privacy-wire.json').read_text())
    for key,name in [('decision','decision.schema.json'),('evidence','evidence.schema.json'),('rights','rights-request.schema.json')]:
        PRIVACY_VALIDATORS[name].validate(wire[key])
    openapi=json.loads((ROOT/'contracts/openapi.json').read_text())
    refs=[]
    def visit(v):
        if isinstance(v,dict):
            for k,x in v.items():
                if k=='$ref' and not x.startswith('#'):refs.append(x);assert (ROOT/'contracts'/x.split('#')[0]).exists(),x
                else:visit(x)
        elif isinstance(v,list):
            for x in v:visit(x)
    visit(openapi)
    sdk_param=next(p for p in openapi['paths']['/v1/sdk-config']['get']['parameters'] if p['name']=='sdk_name')
    assert 'android_kotlin' in sdk_param['schema']['enum']
    catalog=json.loads((ROOT/'contracts/capabilities.json').read_text())
    assert catalog['event_schemas']['android_kotlin']==[3]
    assert all('android_kotlin' in f['platforms'] for f in catalog['features'])
    source=json.loads((ROOT/'contracts/source.json').read_text())
    swift=Path(source['sources']['ios_swift']['path'])
    # Compatibility guard: the shared mobile extension is additive; all non-mobile definitions remain byte-equivalent as objects.
    if swift.exists():
        old=json.loads((swift/'contracts/batch.schema.json').read_text());new=json.loads((ROOT/'contracts/batch.schema.json').read_text())
        old['$defs']['MobileEvent']['properties']['sdk_name']['enum'].append('android_kotlin');assert old==new
    report={'schemas':len(checked),'events':len(batch['events']),'unique_mobile_events':18,'privacy_wire_validated':True,'openapi_local_refs_checked':len(refs),'result':'passed','files':checked}
    (ROOT/'verification/contracts.json').write_text(json.dumps(report,indent=2)+'\n');print(json.dumps(report))
if __name__=='__main__':main()
