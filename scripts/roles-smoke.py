#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""Verify global role HTTP boundaries without starting scenarios or Jobs.
Creates temporary accounts; disables them afterward. Prints IDs for optional cleanup.
"""
import json, os, time, http.cookiejar, urllib.request, urllib.parse, urllib.error
from pathlib import Path

base=os.environ.get('API_BASE','http://127.0.0.1:18080/api/v1')
env={}
for line in Path('.env').read_text().splitlines():
 if '=' in line and not line.startswith('#'):
  k,v=line.split('=',1);env[k]=v.strip().strip('"').strip("'")
class Client:
 def __init__(self):
  self.op=urllib.request.build_opener(urllib.request.HTTPCookieProcessor(http.cookiejar.CookieJar()))
  self.csrf=self.call('/csrf')
 def call(self,path,body=None,method=None,status=200):
  data=None if body is None else json.dumps(body).encode()
  headers={'Content-Type':'application/json'}
  if hasattr(self,'csrf'):headers[self.csrf['headerName']]=self.csrf['token']
  request=urllib.request.Request(base+path,data,headers,method=method or ('POST' if body is not None else 'GET'))
  try:
   response=self.op.open(request);code=response.status;payload=response.read()
  except urllib.error.HTTPError as e:code=e.code;payload=e.read()
  assert code==status,(path,code,status,payload.decode()[:200])
  return json.loads(payload) if payload else None
 def login(self,username,password):
  request=urllib.request.Request(base+'/login',urllib.parse.urlencode({'username':username,'password':password}).encode(),{'Content-Type':'application/x-www-form-urlencoded',self.csrf['headerName']:self.csrf['token']})
  self.op.open(request).read();self.csrf=self.call('/csrf')
admin=Client();admin.login(env.get('ADMIN_USERNAME','admin'),env['ADMIN_PASSWORD'])
created=[];projects=[]
try:
 before={p['id'] for p in admin.call('/projects')}
 for role in ['VIEWER','EDITOR','PROJECT_ADMIN','ADMIN']:
  account=admin.call('/members',{'username':'rolecheck_'+role.lower()+'_'+str(int(time.time())),'password':'role-smoke-password-2026','role':role})
  created.append(account)
  client=Client();client.login(account['username'],'role-smoke-password-2026')
  assert client.call('/me')['role']==role
  assert {p['id'] for p in client.call('/projects')}==before
  assert len(client.call('/inspection-jobs'))==len(admin.call('/inspection-jobs'))
  assert client.call('/runs')['total']>=0
  if role in ['VIEWER','EDITOR']:
   client.call('/projects',{'name':'forbidden','document':{}},status=403)
   client.call('/projects/0/environments/0',{},'PUT',403)
  else:
   project=client.call('/projects',{'name':'全局权限验证_'+role,'document':{}})
   projects.append(project['id'])
   client.call('/projects/'+str(project['id']),method='DELETE')
   projects.remove(project['id'])
  if role!='ADMIN':client.call('/members',status=403)
  else:assert len(client.call('/members'))>=len(created)
  # Missing resource exercises authorization without executing any real scenario.
  client.call('/scenarios/999999999/runs',{},status=403 if role=='VIEWER' else 404)
  if role=='EDITOR':
   downgraded=admin.call('/members/'+str(account['id']),{'version':account['version'],'role':'VIEWER'},'PATCH')
   account.update(downgraded)
   assert client.call('/me')['role']=='VIEWER'
   client.call('/inspection-jobs/999999999/pause',{},status=403)
  disabled=admin.call('/members/'+str(account['id']),{'version':account['version'],'enabled':False},'PATCH')
  account.update(disabled)
  client.call('/projects',status=403)
 print(json.dumps({'status':'passed','roles':4,'createdAccountIds':[a['id'] for a in created]},ensure_ascii=False))
finally:
 for project in projects:admin.call('/projects/'+str(project),method='DELETE')
 for account in created:
  latest=next(a for a in admin.call('/members') if a['id']==account['id'])
  if latest['enabled']:admin.call('/members/'+str(account['id']),{'version':latest['version'],'enabled':False},'PATCH')
