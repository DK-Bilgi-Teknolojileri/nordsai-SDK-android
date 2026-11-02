#!/usr/bin/env python3
"""Loopback-only contract fixture. Never deploy this as the company backend."""
import argparse
import datetime as dt
import hashlib
import json
import math
import socket
import sqlite3
import threading
from decimal import Decimal
from http.server import ThreadingHTTPServer, BaseHTTPRequestHandler
from pathlib import Path
from urllib.parse import parse_qs, urlparse
from jsonschema import Draft202012Validator, FormatChecker
from referencing import Registry, Resource
PRIVACY_SCHEMAS = {}

ROOT = Path(__file__).resolve().parents[1]
SCHEMAS = {p.name: json.loads(p.read_text()) for p in (ROOT / 'contracts').glob('*.schema.json')}
VALIDATORS = {k: Draft202012Validator(v, format_checker=FormatChecker()) for k, v in SCHEMAS.items()}
PRIVACY_SCHEMAS = {p.name: json.loads(p.read_text()) for p in (ROOT/'privacy').glob('*.schema.json')}
privacy_registry = Registry().with_resources(('https://fixture/'+name, Resource.from_contents(value)) for name,value in PRIVACY_SCHEMAS.items())
PRIVACY_VALIDATORS = {name: Draft202012Validator(value, registry=privacy_registry, format_checker=FormatChecker()) for name,value in PRIVACY_SCHEMAS.items()}
# Relative references resolve against this local fixture URI, without network access.
for name,value in PRIVACY_SCHEMAS.items():
    value['$id']='https://fixture/'+name
PRIVACY_VALIDATORS = {name: Draft202012Validator(value, registry=Registry().with_resources(('https://fixture/'+n,Resource.from_contents(v)) for n,v in PRIVACY_SCHEMAS.items()), format_checker=FormatChecker()) for name,value in PRIVACY_SCHEMAS.items()}
FAMILIES = ('react_native', 'ios_swift', 'android_kotlin')
COUNTERS = ('foreground_ms', 'active_ms', 'idle_ms', 'loading_ms', 'interrupted_ms')

def canonical(value): return json.dumps(value, sort_keys=True, separators=(',', ':'), ensure_ascii=False)
def utc(value): return dt.datetime.fromisoformat(value.replace('Z', '+00:00'))
def now(): return dt.datetime.now(dt.timezone.utc)

def validate_semantics(event):
    p = event['properties']
    for a in p['attributes']:
        if a['type'] == 'integer' and not -(2**63) <= int(a['value']) <= 2**63-1: raise ValueError('Int64')
        if a['type'] == 'number' and not math.isfinite(float(a['value'])): raise ValueError('finite')
        if a['type'] == 'decimal':
            d = Decimal(a['value']).normalize(); coefficient = int(''.join(map(str, d.as_tuple().digits)))
            if abs(d) > Decimal('79228162514264337593543950335') or max(0, -d.as_tuple().exponent) > 28 or coefficient > 79228162514264337593543950335: raise ValueError('decimal')
    keys = [a['key'] for a in p['attributes']]
    if len(keys) != len(set(keys)): raise ValueError('duplicate attribute')
    if event['event_name'] == 'custom_event' and not any(a['key'] == 'custom_name' and a['type'] == 'string' for a in p['attributes']): raise ValueError('custom_name')
    if 'revenue' in p and Decimal(p['revenue']) > Decimal('79228162514264337593543950335'): raise ValueError('revenue')
    if 'usage' in p:
        u = p['usage']
        if u['foreground_ms'] != sum(u[k] for k in COUNTERS[1:]) or u['elapsed_ms'] < u['foreground_ms']: raise ValueError('invalid_usage')
        dates = [d['date_utc'] for d in u['days']]
        if dates != sorted(set(dates)): raise ValueError('invalid_usage')
        for d in u['days']:
            if d['foreground_ms'] != sum(d[k] for k in COUNTERS[1:]) or d['foreground_ms'] > 86400000: raise ValueError('invalid_usage')
        if any(sum(d[k] for d in u['days']) != u[k] for k in COUNTERS): raise ValueError('invalid_usage')
        anchor = utc(u['session_anchor_utc'])
        end = anchor + dt.timedelta(milliseconds=u['elapsed_ms'])
        if any(not anchor.date().isoformat() <= d <= end.date().isoformat() for d in dates): raise ValueError('invalid_usage')

class State:
    def __init__(self, path):
        self.lock = threading.RLock()
        self.db = sqlite3.connect(path, check_same_thread=False)
        self.db.execute('PRAGMA journal_mode=WAL'); self.db.execute('PRAGMA synchronous=FULL')
        self.db.executescript('''CREATE TABLE IF NOT EXISTS events (scope TEXT, id TEXT, hash TEXT, payload TEXT, PRIMARY KEY(scope,id));
            CREATE TABLE IF NOT EXISTS policies (scope TEXT PRIMARY KEY,payload TEXT);
            CREATE TABLE IF NOT EXISTS stats (key TEXT PRIMARY KEY,value INTEGER);
            CREATE TABLE IF NOT EXISTS decisions (id TEXT PRIMARY KEY, installation TEXT, payload TEXT, revoked INTEGER DEFAULT 0);
            CREATE TABLE IF NOT EXISTS heads (scope TEXT PRIMARY KEY, id TEXT);
            CREATE TABLE IF NOT EXISTS tombstones (id TEXT PRIMARY KEY);
            CREATE TABLE IF NOT EXISTS rights (id TEXT PRIMARY KEY, payload TEXT, result TEXT);''')
        self.mode = 'normal'; self.status = 200; self.config_status = 200; self.max_batch_events = 100
        self.posts = 0; self.gets = 0; self.duplicates = 0
    def policy(self, app, env, sdk):
        scope = f'{app}|{env}|{sdk}'
        row = self.db.execute('SELECT payload FROM policies WHERE scope=?', (scope,)).fetchone()
        if row: return json.loads(row[0])
        modules = {f['id']: f['default_enabled'] for f in json.loads((ROOT/'contracts/capabilities.json').read_text())['features']}
        return {'config_version':1,'catalog_version':1,'app_id':app,'environment':env,'revision':1,
            'expires_at_utc':(now()+dt.timedelta(days=1)).isoformat(timespec='milliseconds').replace('+00:00','Z'),
            'modules':modules,'settings':{'checkpoint_interval_ms':1000}}
    def inspect(self):
        rows = [json.loads(r[0]) for r in self.db.execute('SELECT payload FROM events ORDER BY rowid')]
        # Cumulative checkpoint projection: select highest index, never sum checkpoints.
        sessions = {}
        for e in rows:
            key = '|'.join(str(e[k]) for k in ('game_id','environment','sdk_name','installation_id','session_id'))
            u = e['properties'].get('usage')
            if u and u['checkpoint_index'] > sessions.get(key,{}).get('checkpoint_index',0): sessions[key] = u
        return {'events':rows,'event_count':len(rows),'post_requests':self.posts,'config_requests':self.gets,'duplicates':self.duplicates,'sessions':sessions,'mode':self.mode}

PANEL = (ROOT / 'tools/panel.html').read_text()

class Handler(BaseHTTPRequestHandler):
    def setup(self):
        super().setup(); self.connection.settimeout(5)
    def log_message(self, *_): pass
    @property
    def state(self): return self.server.state
    def reply(self, status, value=None, headers=None):
        data = (value if isinstance(value,str) else canonical(value or {})).encode()
        self.send_response(status); self.send_header('Connection','close'); self.close_connection=True; self.send_header('Content-Type','text/html; charset=utf-8' if isinstance(value,str) else 'application/json')
        for k,v in (headers or {}).items(): self.send_header(k,str(v))
        self.send_header('Content-Length',str(len(data))); self.end_headers(); self.wfile.write(data)
    def body(self, limit=262144):
        if hasattr(self,'_incoming'):
            if len(self._incoming)>limit: raise OverflowError()
            return json.loads(self._incoming)
        n = int(self.headers.get('Content-Length','0'))
        if not 0 < n <= limit: raise OverflowError()
        return json.loads(self.rfile.read(n))
    def authorized(self):
        if self.headers.get('X-Nords-Public-Key') != 'local-public-key': self.reply(401); return False
        return True
    def do_GET(self):
        with self.state.lock:
            url = urlparse(self.path)
            if url.path == '/': return self.reply(200, PANEL)
            if url.path == '/__state': return self.reply(200, self.state.inspect())
            if url.path != '/v1/sdk-config': return self.reply(404)
            if not self.authorized(): return
            q = parse_qs(url.query)
            if q.get('app_id') != ['test-app'] or q.get('environment') != ['development'] or q.get('sdk_name',[''])[0] not in FAMILIES or q.get('catalog_version') != ['1']: return self.reply(403)
            self.state.gets += 1
            if self.state.config_status != 200: return self.reply(self.state.config_status, headers={'Retry-After':'1'})
            c = self.state.policy('test-app','development',q['sdk_name'][0]); return self.reply(200, c)
    def proof(self, e):
        attrs=e['properties']['attributes']
        ids=[a['value'] for a in attrs if a['key']=='nords_privacy_id' and a['type']=='string']
        if not ids: return None  # Legacy fixture projects; managed rollout is a production tenant policy.
        row=self.state.db.execute('SELECT installation,payload,revoked FROM decisions WHERE id=?',(ids[0],)).fetchone()
        if not row: return 'pending'
        evidence=json.loads(row[1]); d=evidence['decision']
        if row[2] or row[0]!=e['installation_id'] or d['app_id']!=e['game_id'] or d['environment']!=e['environment'] or utc(d['expires_at_utc'])<=now(): return 'invalid_event'
        purposes=['analytics']
        if e['event_name'] in ('loading_summary','handled_error'): purposes.append('diagnostics')
        if e['event_name'] in ('ad_revenue_reported','attribution_reported'): purposes.append('advertising_measurement')
        if any(d['purposes'][p]!='granted' for p in purposes): return 'invalid_event'
        if d['audience']=='under_age_of_consent' and (d['parental_authorization']!='host_verified' or 'advertising_measurement' in purposes): return 'invalid_event'
        return None
    def privacy(self):
        if self.headers.get('Authorization')!='Bearer fixture-subject': return self.reply(401)
        b=self.body(16384)
        name='evidence.schema.json' if self.path=='/v1/privacy-decisions' else 'rights-request.schema.json'
        if list(PRIVACY_VALIDATORS[name].iter_errors(b)): return self.reply(400)
        if name=='evidence.schema.json':
            d=b['decision']; identifier=d['decision_id']; scope=d['app_id']+'|'+d['environment']
            if scope!='test-app|development': return self.reply(403)
            old=self.state.db.execute('SELECT payload FROM decisions WHERE id=?',(identifier,)).fetchone()
            if old: return self.reply(200 if old[0]==canonical(b) else 409,{'status':'recorded'})
            grant=d['purposes']['analytics']=='granted'
            if grant and (utc(d['expires_at_utc'])<=now() or b['installation_id'] is None): return self.reply(400)
            if grant and self.state.db.execute('SELECT 1 FROM tombstones WHERE id=?',(identifier,)).fetchone(): return self.reply(409)
            head=self.state.db.execute('SELECT id FROM heads WHERE scope=?',(scope,)).fetchone()
            if grant and head and b['supersedes_decision_id']!=head[0]: return self.reply(409)
            with self.state.db:
                predecessor=b['supersedes_decision_id']
                if predecessor:
                    self.state.db.execute('UPDATE decisions SET revoked=1 WHERE id=?',(predecessor,))
                    self.state.db.execute('INSERT OR IGNORE INTO tombstones VALUES (?)',(predecessor,))
                if head: self.state.db.execute('UPDATE decisions SET revoked=1 WHERE id=?',(head[0],))
                self.state.db.execute('INSERT INTO decisions VALUES (?,?,?,?)',(identifier,b['installation_id'],canonical(b),0 if grant else 1))
                self.state.db.execute('INSERT OR REPLACE INTO heads VALUES (?,?)',(scope,identifier))
            return self.reply(200,{'status':'recorded','decision_id':identifier})
        if b['app_id']!='test-app' or b['environment']!='development': return self.reply(403)
        old=self.state.db.execute('SELECT payload,result FROM rights WHERE id=?',(b['request_id'],)).fetchone()
        if old: return self.reply(200 if old[0]==canonical(b) else 409,json.loads(old[1]))
        rows=self.state.db.execute('SELECT id,installation FROM decisions WHERE id=? OR installation=?',(b['privacy_decision_id'],b['installation_id'])).fetchall()
        if not rows: return self.reply(403)
        installations={r[1] for r in rows if r[1]}
        events=[e for e in self.state.inspect()['events'] if e['installation_id'] in installations]
        response={'status':'completed','request_id':b['request_id'],'fixture_only':True}
        with self.state.db:
            if b['kind']=='access': response['events']=events
            else:
                for e in events: self.state.db.execute('DELETE FROM events WHERE id=? AND scope=?',(e['event_id'],f"{e['game_id']}|{e['environment']}|{e['sdk_name']}"))
                for identifier,_ in rows: self.state.db.execute('UPDATE decisions SET revoked=1 WHERE id=?',(identifier,));self.state.db.execute('INSERT OR IGNORE INTO tombstones VALUES (?)',(identifier,))
            self.state.db.execute('INSERT INTO rights VALUES (?,?,?)',(b['request_id'],canonical(b),canonical(response)))
        return self.reply(200,response)
    def do_POST(self):
        try:
            n=int(self.headers.get('Content-Length','0'))
            if not 0<n<=262144: raise OverflowError()
            self._incoming=self.rfile.read(n)  # Never hold the state lock while waiting for request bytes.
            with self.state.lock: self.post()
        except OverflowError: self.reply(413)
        except (ValueError, KeyError, TypeError): self.reply(400)
        except (TimeoutError, ConnectionError): self.close_connection=True
    def post(self):
        if self.path in ('/v1/privacy-decisions','/v1/privacy-requests'): return self.privacy()
        if self.path == '/__control':
            b = self.body(65536)
            if b.get('reset_fixture'):
                with self.state.db:
                    for table in ('events','policies','stats','decisions','heads','tombstones','rights'):
                        self.state.db.execute('DELETE FROM '+table)
                self.state.posts=0;self.state.gets=0;self.state.duplicates=0
            for key in ('mode','status','config_status','max_batch_events'):
                if key in b: setattr(self.state,key,b[key])
            if 'modules' in b or 'expires_at_utc' in b:
                sdk = b.get('sdk_name','android_kotlin'); assert sdk in FAMILIES
                c = self.state.policy('test-app','development',sdk); c['revision'] += 1
                c['modules'].update(b.get('modules',{})); c['expires_at_utc'] = b.get('expires_at_utc',(now()+dt.timedelta(days=1)).isoformat(timespec='milliseconds').replace('+00:00','Z'))
                VALIDATORS['features.schema.json'].validate(c)
                self.state.db.execute('INSERT OR REPLACE INTO policies VALUES (?,?)',(f'test-app|development|{sdk}',canonical(c))); self.state.db.commit()
            return self.reply(200, self.state.inspect())
        if self.path != '/v1/event-batches': return self.reply(404)
        if not self.authorized(): return
        self.state.posts += 1
        if self.state.status != 200: return self.reply(self.state.status, headers={'Retry-After':'1'})
        b = self.body()
        errors = list(VALIDATORS['batch.schema.json'].iter_errors(b))
        if errors: return self.reply(400, {'error':'schema','path':list(errors[0].absolute_path)})
        if len(b['events']) > self.state.max_batch_events: return self.reply(413)
        if any(e['game_id'] != 'test-app' or e['environment'] != 'development' or e['sdk_name'] not in FAMILIES for e in b['events']): return self.reply(403)
        if len({e['event_id'] for e in b['events']}) != len(b['events']): return self.reply(400)
        if any(self.proof(e)=='pending' for e in b['events']): return self.reply(425,headers={'Retry-After':'1'})
        accepted=[]; rejected=[]
        with self.state.db:
            for e in b['events']:
                code = self.proof(e)
                try: validate_semantics(e)
                except (ValueError, ArithmeticError): code = 'invalid_usage' if 'usage' in e['properties'] else 'invalid_event'
                if self.state.mode in ('transient','terminal','unsupported'): code = {'transient':'transient_store_failure','terminal':'invalid_event','unsupported':'unsupported_schema'}[self.state.mode]
                payload=canonical(e); digest=hashlib.sha256(payload.encode()).hexdigest(); scope=f"{e['game_id']}|{e['environment']}|{e['sdk_name']}"
                old = self.state.db.execute('SELECT hash FROM events WHERE scope=? AND id=?',(scope,e['event_id'])).fetchone()
                if old and old[0] != digest: code = 'event_id_conflict'
                if code: rejected.append({'event_id':e['event_id'],'code':code,'retryable':code=='transient_store_failure'}); continue
                if old: self.state.duplicates += 1
                else: self.state.db.execute('INSERT INTO events VALUES (?,?,?,?)',(scope,e['event_id'],digest,payload))
                accepted.append(e['event_id'])
        # ACK is deliberately after the durable commit. Lost receipts cause scoped event dedup on retry.
        receipt={'batch_id':b['batch_id'],'accepted_event_ids':accepted,'rejected_events':rejected}
        if self.state.mode == 'drop_after_commit': self.connection.shutdown(socket.SHUT_RDWR); self.connection.close(); return
        if self.state.mode == 'empty_ack': receipt['accepted_event_ids']=[]; receipt['rejected_events']=[]
        if self.state.mode == 'duplicate_ack' and accepted: receipt['accepted_event_ids'].append(accepted[0])
        return self.reply(200,receipt)

def server(port, path):
    s = ThreadingHTTPServer(('127.0.0.1',port),Handler); s.state=State(path); return s
if __name__ == '__main__':
    p=argparse.ArgumentParser(); p.add_argument('--port',type=int,default=8765); p.add_argument('--db',default='output/collector.sqlite'); a=p.parse_args()
    Path(a.db).parent.mkdir(parents=True,exist_ok=True)
    s=server(a.port,a.db); print(f'Local fixture http://127.0.0.1:{s.server_port}',flush=True); s.serve_forever()
