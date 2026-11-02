#!/usr/bin/env python3
import copy
import json
import tempfile
import threading
import unittest
import urllib.request
import urllib.error
from pathlib import Path
from collector import server, ROOT, validate_semantics, VALIDATORS

class CollectorTest(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.s = server(0, str(Path(self.tmp.name)/'db.sqlite'))
        self.t = threading.Thread(target=self.s.serve_forever, daemon=True); self.t.start()
        self.base = f'http://127.0.0.1:{self.s.server_port}'
        self.batch = json.loads((ROOT/'contracts/examples/batch-kotlin.json').read_text())
    def tearDown(self): self.s.shutdown(); self.s.server_close(); self.s.state.db.close(); self.tmp.cleanup()
    def call(self, path, body=None, key='local-public-key'):
        req=urllib.request.Request(self.base+path, data=json.dumps(body).encode() if body is not None else None, headers={'X-Nords-Public-Key':key,'Content-Type':'application/json','Authorization':'Bearer fixture-subject'})
        try:
            with urllib.request.urlopen(req) as r: return r.status,json.load(r)
        except urllib.error.HTTPError as e: return e.code,json.load(e)
    def test_schema_and_durable_ack(self):
        status,r=self.call('/v1/event-batches',self.batch); self.assertEqual(200,status)
        VALIDATORS['receipt.schema.json'].validate(r)
        self.assertEqual(len(self.batch['events']),len(r['accepted_event_ids']))
        import sqlite3
        with sqlite3.connect(Path(self.tmp.name)/'db.sqlite') as db: self.assertEqual(len(self.batch['events']),db.execute('SELECT COUNT(*) FROM events').fetchone()[0])
    def test_replay_new_batch_id_deduplicates(self):
        self.call('/v1/event-batches',self.batch)
        self.batch['batch_id']='d307b885-9f1c-4d33-92c0-531f783ba655'
        status,r=self.call('/v1/event-batches',self.batch); self.assertEqual(200,status)
        _,s=self.call('/__state'); self.assertEqual(len(self.batch['events']),s['event_count']); self.assertEqual(len(self.batch['events']),s['duplicates'])
    def test_conflicting_event_id_is_terminal(self):
        self.call('/v1/event-batches',self.batch); self.batch['events'][0]['app_version']='changed'
        _,r=self.call('/v1/event-batches',self.batch); self.assertEqual('event_id_conflict',r['rejected_events'][0]['code']); self.assertFalse(r['rejected_events'][0]['retryable'])
    def test_scope_and_public_key_authorization(self):
        self.assertEqual(401,self.call('/v1/event-batches',self.batch,key='wrong')[0])
        self.batch['events'][0]['game_id']='other-tenant'; self.assertEqual(403,self.call('/v1/event-batches',self.batch)[0])
    def test_all_mobile_families_and_config_scope(self):
        for sdk in ('react_native','ios_swift','android_kotlin'):
            b=copy.deepcopy(self.batch)
            for e in b['events']: e['sdk_name']=sdk
            self.assertEqual(200,self.call('/v1/event-batches',b)[0])
            status,c=self.call('/v1/sdk-config?app_id=test-app&environment=development&sdk_name='+sdk+'&catalog_version=1')
            self.assertEqual(200,status); VALIDATORS['features.schema.json'].validate(c)
        self.call('/__control',{'modules':{'actions':False},'sdk_name':'android_kotlin'})
        for sdk in ('react_native','ios_swift','android_kotlin'):
            _,c=self.call('/v1/sdk-config?app_id=test-app&environment=development&sdk_name='+sdk+'&catalog_version=1')
            self.assertEqual(sdk!='android_kotlin',c['modules']['actions'])
    def test_invalid_usage_is_not_acked_as_accepted(self):
        event=next(e for e in self.batch['events'] if 'usage' in e['properties'])
        event['properties']['usage']['foreground_ms']+=1
        _,r=self.call('/v1/event-batches',self.batch)
        self.assertTrue(any(x['event_id']==event['event_id'] and x['code']=='invalid_usage' for x in r['rejected_events']))
    def test_unknown_schema_is_rejected(self):
        self.batch['events'][0]['schema_version']=999; self.assertEqual(400,self.call('/v1/event-batches',self.batch)[0])
    def test_commit_survives_lost_response(self):
        self.call('/__control',{'mode':'drop_after_commit'})
        with self.assertRaises(Exception): self.call('/v1/event-batches',self.batch)
        self.call('/__control',{'mode':'normal'}); self.call('/v1/event-batches',self.batch)
        _,s=self.call('/__state'); self.assertEqual(len(self.batch['events']),s['event_count']); self.assertGreater(s['duplicates'],0)
    def test_projection_uses_highest_checkpoint(self):
        self.call('/v1/event-batches',self.batch); _,s=self.call('/__state')
        usages=[e['properties']['usage'] for e in self.batch['events'] if 'usage' in e['properties']]
        self.assertEqual(max(u['checkpoint_index'] for u in usages),next(iter(s['sessions'].values()))['checkpoint_index'])

    def managed(self):
        wire=json.loads((ROOT/'verification/customer-privacy-wire.json').read_text())
        b=copy.deepcopy(self.batch)
        for e in b['events']:
            e['installation_id']=wire['evidence']['installation_id']
            e['properties']['attributes']=[a for a in e['properties']['attributes'] if a['key']!='nords_privacy_id']+[{'key':'nords_privacy_id','type':'string','value':wire['decision']['decision_id']}]
        return wire,b
    def test_managed_unknown_proof_waits_for_authenticated_evidence(self):
        wire,b=self.managed()
        self.assertEqual(425,self.call('/v1/event-batches',b)[0])
        self.assertEqual(200,self.call('/v1/privacy-decisions',wire['evidence'])[0])
        self.assertEqual(200,self.call('/v1/privacy-decisions',wire['evidence'])[0])
        # Diagnostics purpose was not granted by the real Kotlin decision.
        _,r=self.call('/v1/event-batches',b)
        denied={e['event_id'] for e in b['events'] if e['event_name'] in ('handled_error','loading_summary','ad_revenue_reported','attribution_reported')}
        self.assertEqual(denied,{x['event_id'] for x in r['rejected_events']})
        altered=copy.deepcopy(wire['evidence']);altered['decision']['notice_version']='changed'
        self.assertEqual(409,self.call('/v1/privacy-decisions',altered)[0])
    def test_authenticated_withdrawal_suppresses_old_proof(self):
        import uuid
        wire,b=self.managed();self.call('/v1/privacy-decisions',wire['evidence'])
        denial=copy.deepcopy(wire['evidence']);denial['supersedes_decision_id']=wire['decision']['decision_id']
        denial['previous_installation_id']=wire['evidence']['installation_id'];denial['installation_id']=None
        denial['decision']['decision_id']=str(uuid.uuid4())
        denial['decision']['purposes']={p:'denied' for p in denial['decision']['purposes']}
        self.assertEqual(200,self.call('/v1/privacy-decisions',denial)[0])
        _,r=self.call('/v1/event-batches',b);self.assertEqual(len(b['events']),len(r['rejected_events']))
        self.assertTrue(all(x['code']=='invalid_event' and x['retryable'] is False for x in r['rejected_events']))
    def test_authenticated_access_erase_and_replay_suppression(self):
        import uuid
        wire,b=self.managed();self.call('/v1/privacy-decisions',wire['evidence']);self.call('/v1/event-batches',b)
        rights=copy.deepcopy(wire['rights'])
        status,r=self.call('/v1/privacy-requests',rights);self.assertEqual(200,status);self.assertTrue(r['events'])
        rights['kind']='erase';rights['request_id']=str(uuid.uuid4())
        self.assertEqual(200,self.call('/v1/privacy-requests',rights)[0]);self.assertEqual(200,self.call('/v1/privacy-requests',rights)[0])
        self.assertEqual(0,self.call('/__state')[1]['event_count'])
        _,r=self.call('/v1/event-batches',b);self.assertFalse(r['accepted_event_ids'])
    def test_public_sdk_key_does_not_authenticate_privacy_subject(self):
        wire,_=self.managed()
        req=urllib.request.Request(self.base+'/v1/privacy-decisions',data=json.dumps(wire['evidence']).encode(),headers={'X-Nords-Public-Key':'local-public-key','Content-Type':'application/json'})
        with self.assertRaises(urllib.error.HTTPError) as err:urllib.request.urlopen(req)
        self.assertEqual(401,err.exception.code)

if __name__=='__main__':
    result=unittest.TextTestRunner(verbosity=2).run(unittest.defaultTestLoader.loadTestsFromTestCase(CollectorTest))
    (ROOT/'verification/collector-tests.json').write_text(json.dumps({'tests':result.testsRun,'failures':len(result.failures),'errors':len(result.errors)},indent=2)+'\n')
    raise SystemExit(not result.wasSuccessful())
