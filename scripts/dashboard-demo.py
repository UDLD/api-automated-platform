#!/usr/bin/env python3
# coding: utf-8
"""Local dashboard demo: `serve` starts mock HTTP; `seed` creates five editor users and 30 cases.
Credentials and created IDs are saved only in ignored .runtime/dashboard-demo.json.
Re-running seed resumes the same manifest; it never resets existing accounts.
"""
import argparse, json, secrets, time
from pathlib import Path
from http.server import ThreadingHTTPServer, BaseHTTPRequestHandler

ROOT=Path(__file__).resolve().parents[1]
MANIFEST=ROOT/'.runtime/dashboard-demo.json'

def serve(port):
 class Mock(BaseHTTPRequestHandler):
  def do_GET(self):
   body=json.dumps({'ok':True,'service':'dashboard-demo','items':[{'id':1,'state':'PAID'},{'id':2,'state':'PAID'}]}).encode()
   self.send_response(200);self.send_header('Content-Type','application/json');self.send_header('Content-Length',str(len(body)));self.end_headers();self.wfile.write(body)
  def log_message(self,*args):pass
 print(f'Dashboard demo mock listening on http://127.0.0.1:{port}',flush=True)
 ThreadingHTTPServer(('127.0.0.1',port),Mock).serve_forever()

def seed(port):
 import os
 os.chdir(ROOT)
 scope={}
 exec(compile((ROOT/'scripts/roles-smoke.py').read_text().split('admin=Client();')[0],'roles-client','exec'),scope)
 Client,env=scope['Client'],scope['env']
 admin=Client();admin.login(env.get('ADMIN_USER','admin'),env['ADMIN_PASSWORD'])
 import urllib.request
 with urllib.request.urlopen(f'http://127.0.0.1:{port}/health',timeout=3) as response:assert response.status==200
 MANIFEST.parent.mkdir(exist_ok=True)
 if MANIFEST.exists():data=json.loads(MANIFEST.read_text())
 else:
  names={u['username'] for u in admin.call('/members')}
  if any(f'test{i:02}' in names for i in range(1,6)):raise RuntimeError('test01–test05 already exist; refusing to alter existing accounts')
  data={'password':secrets.token_urlsafe(18),'users':[],'cases':[],'port':port}
 def save():
  MANIFEST.touch(mode=0o600,exist_ok=True);MANIFEST.chmod(0o600);MANIFEST.write_text(json.dumps(data,ensure_ascii=False,indent=2))
 save()
 if 'projectId' not in data:
  data['projectId']=admin.call('/projects',{'name':'数据大盘演示 · 五人协作','document':{'description':'演示数据：本地模拟接口，包含预期失败与未执行用例。'}})['id'];save()
 project=data['projectId']
 for code in ['Test','Pre']:
  e=next(e for e in admin.call(f'/projects/{project}/environments') if e['code']==code)
  admin.call(f'/projects/{project}/environments/{e["id"]}',{'name':e['name'],'version':e['version'],'document':{'services':{'default':f'http://127.0.0.1:{port}'},'variables':{'demo':True,'tier':code},'secrets':{}}},'PUT')
 if 'apiId' not in data:
  data['apiId']=admin.call(f'/projects/{project}/apis',{'name':'演示 · 订单查询（本地模拟）','document':{'method':'GET','service':'default','path':'/orders'}})['id'];save()
 for index,(total,failed,unexecuted) in enumerate([(4,1,1),(5,1,1),(6,2,1),(7,2,2),(8,2,2)],1):
  username=f'test{index:02}'
  user=next((u for u in data['users'] if u['username']==username),None)
  if user is None:
   account=admin.call('/members',{'username':username,'password':data['password'],'role':'EDITOR','enabled':True})
   user={'id':account['id'],'username':username};data['users'].append(user);save()
  client=Client();client.login(username,data['password'])
  for number in range(1,total+1):
   existing=next((c for c in data['cases'] if c['username']==username and c['number']==number),None)
   executed=total-unexecuted
   intended='UNEXECUTED' if number>executed else 'FAILED' if number>executed-failed else 'PASSED'
   kind='SIMPLE_CASE' if number%2 else 'SCENARIO'
   route='simple-cases' if kind=='SIMPLE_CASE' else 'scenarios'
   if existing is None:
    request={'id':'request','type':'HTTP','name':'查询订单并检查响应','apiId':data['apiId'],'projectId':project,'assertions':[{'source':'STATUS','operator':'EQ','expected':201 if intended=='FAILED' else 200},{'source':'BODY','path':'$.ok','operator':'EQ','expected':True}]}
    steps=[request]
    if kind=='SCENARIO':
     steps=[{'id':'prepare','type':'SET_VARIABLE','name':'演示执行人','value':username},request,{'id':'condition','type':'IF','name':'判断演示环境','condition':{'operator':'EQ','left':'${env.demo}','right':True},'then':[{'id':'each','type':'FOREACH','name':'逐条检查订单','collection':[1,2],'children':[{'id':'wait','type':'WAIT','name':'模拟处理耗时','durationMs':10}]}],'else':[]}]
    name=f'{username} · {"接口" if kind=="SIMPLE_CASE" else "场景"} · {number:02} · { {"PASSED":"正常通过","FAILED":"预期失败","UNEXECUTED":"待验证"}[intended] }'
    doc={'supportedEnvironments':['Test','Pre'],'steps':steps}
    if kind=='SCENARIO':doc['finally']=[{'id':'cleanup','type':'SET_VARIABLE','name':'清理标记','value':True}]
    created=client.call(f'/projects/{project}/{route}',{'name':name,'document':doc})
    existing={'id':created['id'],'username':username,'number':number,'kind':kind,'intended':intended};data['cases'].append(existing);save()
   if intended!='UNEXECUTED':
    if 'runId' not in existing:
     existing['runId']=client.call(f'/{route}/{existing["id"]}/runs',{'environmentCode':'Pre' if number%3==0 else 'Test'},status=202)['id'];save()
    deadline=time.monotonic()+60
    while time.monotonic()<deadline:
     run=client.call(f'/runs/{existing["runId"]}')
     if run['status'] not in ['QUEUED','RUNNING']:break
     time.sleep(.3)
    else:raise RuntimeError('Run did not finish; re-run seed to resume')
    existing['actual']=run['status'];save()
    assert run['status']==intended,(existing['id'],run['status'],intended)
  print(f'{username}: {total} cases, {total-unexecuted-failed} passed, {failed} failed, {unexecuted} unexecuted',flush=True)
 view=admin.call('/dashboard')
 for user in data['users']:
  person=next(p for p in view['people'] if p['creator']==user['username'])
  assert person['total']==len([c for c in data['cases'] if c['username']==user['username']])
 print(f'Completed. Credentials and resource IDs: {MANIFEST}',flush=True)

if __name__=='__main__':
 p=argparse.ArgumentParser(description=__doc__);p.add_argument('action',choices=['serve','seed']);p.add_argument('--port',type=int,default=19100);a=p.parse_args()
 serve(a.port) if a.action=='serve' else seed(a.port)
