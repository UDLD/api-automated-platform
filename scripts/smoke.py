import os,json,urllib.request,urllib.parse,http.cookiejar,threading,time
from http.server import HTTPServer,BaseHTTPRequestHandler
from pathlib import Path
class Mock(BaseHTTPRequestHandler):
 def do_GET(self):
  self.send_response(200);self.send_header('Content-Type','application/json');self.end_headers();self.wfile.write(json.dumps({'data':{'token':'test-secret-token','items':[1,2,3],'status':'PAID','origin':'foreign' if self.server.server_port==19093 else 'source','tier':urllib.parse.parse_qs(urllib.parse.urlparse(self.path).query).get('tier',[''])[0],'tenant':urllib.parse.parse_qs(urllib.parse.urlparse(self.path).query).get('tenant',[''])[0]}}).encode())
 def log_message(self,*args):pass
server=HTTPServer(('127.0.0.1',19092),Mock);threading.Thread(target=server.serve_forever,daemon=True).start()
foreign_server=HTTPServer(('127.0.0.1',19093),Mock);threading.Thread(target=foreign_server.serve_forever,daemon=True).start()
env=dict(line.split('=',1) for line in Path('.env').read_text().splitlines() if '=' in line)
base='http://127.0.0.1:18080/api/v1';op=urllib.request.build_opener(urllib.request.HTTPCookieProcessor(http.cookiejar.CookieJar()))
def csrf():return json.load(op.open(base+'/csrf'))
token=csrf()
def call(path,body=None,method=None):
 headers={'Content-Type':'application/json',token['headerName']:token['token']};data=None if body is None else json.dumps(body).encode();req=urllib.request.Request(base+path,data,headers,method=method or ('POST' if body is not None else 'GET'))
 try:return json.load(op.open(req))
 except urllib.error.HTTPError as e:raise RuntimeError(str(e.code)+' '+e.read().decode())
def configure(project,code,document):
 item=next(e for e in call(f'/projects/{project}/environments') if e['code']==code)
 return call(f'/projects/{project}/environments/{item["id"]}',{'name':item['name'],'version':item['version'],'document':document},'PUT')['id']
req=urllib.request.Request(base+'/login',urllib.parse.urlencode({'username':env['ADMIN_USER'],'password':env['ADMIN_PASSWORD']}).encode(),{'Content-Type':'application/x-www-form-urlencoded',token['headerName']:token['token']})
op.open(req).read();token=csrf()
p=call('/projects',{'name':'联调验证项目','document':{}})['id']
assert [item['code'] for item in call(f'/projects/{p}/environments')]==['Test','Pre','Pro','Res']
e=configure(p,'Test',{'services':{'default':'http://127.0.0.1:19092'},'variables':{'tenant':123,'tier':'Test'},'secrets':{'password':'do-not-print'}})
pre=configure(p,'Pre',{'services':{'default':'http://127.0.0.1:19092'},'variables':{'tenant':123,'tier':'Pre'},'secrets':{'password':'do-not-print'}})
a=call(f'/projects/{p}/apis',{'name':'查询状态','document':{'service':'default','method':'GET','path':'/status','query':{'tier':'${env.tier}'}}})['id'];av=a
steps=[{'id':'login','type':'HTTP','apiId':av,'extract':[{'name':'token','source':'BODY','path':'$.data.token'},{'name':'items','source':'BODY','path':'$.data.items'}],'assertions':[{'source':'STATUS','operator':'EQ','expected':200}]},{'id':'branch','type':'IF','condition':{'left':'${env.tenant}','operator':'EQ','right':123},'then':[{'id':'each','type':'FOREACH','collection':'${vars.items}','children':[{'id':'set','type':'SET_VARIABLE','name':'last','value':'${loop.item}'}]}],'else':[{'id':'fail','type':'TERMINATE','result':'FAILED'}]},{'id':'poll','type':'POLL','maxIterations':2,'timeoutMs':2000,'intervalMs':10,'until':{'left':'${vars.last}','operator':'EQ','right':3},'children':[{'id':'status','type':'HTTP','apiId':av,'assertions':[{'source':'BODY','path':'$.data.status','operator':'EQ','expected':'PAID'}]}]}]
steps[0]['assertions'].append({'source':'BODY','path':'$.data.tier','operator':'EQ','expected':'${run.expectedTier}'})
foreign=call('/projects',{'name':'跨项目接口验证','document':{}})['id']
foreign_env=configure(foreign,'Test',{'services':{'default':'http://127.0.0.1:19093'},'variables':{'tenant':'foreign-tenant','tier':'Test'}})
foreign_pre=configure(foreign,'Pre',{'services':{'default':'http://127.0.0.1:19093'},'variables':{'tenant':'foreign-tenant','tier':'Pre'}})
foreign_api=call(f'/projects/{foreign}/apis',{'name':'跨项目查询','document':{'method':'GET','service':'default','path':'/foreign','query':{'tenant':'${env.tenant}','tier':'${env.tier}'}}})['id']
steps.append({'id':'foreign_http','type':'HTTP','apiId':foreign_api,'projectId':foreign,'environmentId':foreign_env,'assertions':[{'source':'BODY','path':'$.data.origin','operator':'EQ','expected':'foreign'},{'source':'BODY','path':'$.data.tenant','operator':'EQ','expected':'foreign-tenant'}]})
steps[-1]['assertions'].append({'source':'BODY','path':'$.data.tier','operator':'EQ','expected':'${run.expectedTier}'})
steps.append({'id':'scope_restored','type':'IF','condition':{'operator':'EQ','left':'${env.tenant}','right':123},'then':[],'else':[{'id':'scope_fail','type':'TERMINATE','result':'FAILED'}]})
assert all(x['projectId']==p for x in call(f'/apis?projectId={p}'))
s=call(f'/projects/{p}/scenarios',{'name':'完整链路','document':{'schemaVersion':1,'supportedEnvironments':['Test','Pre'],'steps':steps,'finally':[]}})['id'];sv=s
r=call(f'/scenarios/{sv}/runs',{'environmentCode':'Test','params':{'expectedTier':'Test'}})
for i in range(50):
 r=call(f'/runs/{r["id"]}')
 if r['status'] not in ['RUNNING','QUEUED']:break
 time.sleep(.3)
assert r['status']=='PASSED',r
assert r['environmentCode']=='Test'
for body in [{},{'environmentCode':'Pro'},{'environmentCode':'Other'}]:
 try:call(f'/scenarios/{s}/runs',body);raise AssertionError('unsupported environment accepted')
 except RuntimeError as error:assert str(error).startswith('400'),str(error)
try:call(f'/projects/{p}/environments',{'name':'Custom','document':{'services':{}}});raise AssertionError('fifth environment accepted')
except RuntimeError as error:assert str(error).startswith('400')
assert 'test-secret-token' not in json.dumps(r), 'secret leaked'
for result in r['results']:
 for step in result['steps']:
  if step.get('stepRunId'):
   payload=call('/step-runs/'+str(step['stepRunId'])+'/payload')
   assert 'test-secret-token' not in json.dumps(payload), 'payload secret leaked'
assert call('/runs/'+str(r['id']))['results'], 'no stored scenario results'
viewer='smoke_viewer_'+str(int(time.time()))
call('/members',{'username':viewer,'password':'smoke-viewer-password','role':'VIEWER'})
other=call('/projects',{'name':'权限隔离验证','document':{}})['id']
admin_token=token
admin_op=op
op=urllib.request.build_opener(urllib.request.HTTPCookieProcessor(http.cookiejar.CookieJar()))
token=csrf()
req=urllib.request.Request(base+'/login',urllib.parse.urlencode({'username':viewer,'password':'smoke-viewer-password'}).encode(),{'Content-Type':'application/x-www-form-urlencoded',token['headerName']:token['token']})
op.open(req).read();token=csrf()
assert {p,other}.issubset({x['id'] for x in call('/projects')})
assert isinstance(call(f'/projects/{other}/scenarios'),list)
assert call(f'/projects/{p}/environments')[0]['document']['secrets']['password']=='******'
for path,body in [(f'/projects/{p}/scenarios',{'name':'forbidden','document':{}})]:
 try:call(path,body);raise AssertionError('permission bypass')
 except RuntimeError as error:assert str(error).startswith('403'),str(error)
op=admin_op;token=admin_token
temp=call('/projects',{'name':'CRUD 删除验证','document':{}})
temp=call(f'/projects/{temp["id"]}',{'name':'CRUD 修改验证','version':temp['version'],'document':{'description':'修改成功'}},'PATCH')
assert call(f'/projects/{temp["id"]}')['name']=='CRUD 修改验证'
call(f'/projects/{temp["id"]}',method='DELETE')
try:call(f'/projects/{temp["id"]}');raise AssertionError('deleted project visible')
except RuntimeError as error:assert str(error).startswith('404')
current=call(f'/apis?projectId={p}')[0]
updated=dict(current['document']);updated['path']='/status-updated'
call(f'/projects/{p}/apis/{a}',{'name':current['name'],'revision':current['revision'],'document':updated},'PUT')
try:call(f'/apis/{a}/versions',{});raise AssertionError('API publish still exposed')
except RuntimeError as error:assert str(error).startswith('404')
current_scene=next(item for item in call(f'/scenarios?projectIds={p}') if item['id']==s)
changed=dict(current_scene['document']);changed['steps']=list(changed['steps'])+[{'id':'saved_change','type':'SET_VARIABLE','name':'saved_change','value':True}]
call(f'/projects/{p}/scenarios/{s}',{'name':current_scene['name'],'revision':current_scene['revision'],'document':changed},'PUT')
assert all(step['id']!='saved_change' for result in call(f'/runs/{r["id"]}')['results'] for step in result['steps'])
for path in [f'/scenarios/{s}/versions','/scenario-versions']:
 try:call(path,{} if path.endswith('/versions') else None);raise AssertionError('scene release endpoint still exposed')
 except RuntimeError as error:assert str(error).startswith('404'),str(error)
foreign_scene=call(f'/projects/{foreign}/scenarios',{'name':'跨项目独立场景','document':{'supportedEnvironments':['Test','Pre'],'steps':[{'id':'foreign_default','type':'HTTP','apiId':foreign_api,'projectId':foreign,'assertions':[{'source':'BODY','path':'$.data.origin','operator':'EQ','expected':'foreign'},{'source':'BODY','path':'$.data.tenant','operator':'EQ','expected':'foreign-tenant'}]}]}})['id']
foreign_version=foreign_scene
selected=call(f'/scenarios?projectIds={p},{foreign}')
assert {x['projectId'] for x in selected}=={p,foreign}
selected_apis=call(f'/apis?projectIds={p},{foreign}')
assert {x['projectId'] for x in selected_apis}=={p,foreign}
assert len(call('/scenarios'))>=len(selected)
assert len(call('/scenarios?projectIds='))==len(call('/scenarios'))
assert len(call('/apis?projectIds='))==len(call('/apis'))
j=call('/inspection-jobs',{'name':'跨项目全局巡检','scenarioIds':[sv,foreign_version],'environmentCode':'Pre','params':{'expectedTier':'Pre'},'scheduleType':'INTERVAL','intervalSeconds':10,'enabled':True})
assert 'projectId' not in j
assert any(item['id']==j['id'] for item in call('/inspection-jobs'))
manual=call(f'/inspection-jobs/{j["id"]}/runs',{})
time.sleep(12)
allruns=call(f'/runs?jobId={j["id"]}')
assert any(x['triggerType']=='SCHEDULED' for x in allruns['items']),allruns
assert all(x['status']=='PASSED' and x['passedCount']==2 and x['environmentCode']=='Pre' for x in allruns['items']),allruns
assert call('/runs')['total']>=allruns['total']
for item in allruns['items']:
 detail=call(f'/runs/{item["id"]}')
 assert any(step['id']=='saved_change' for result in detail['results'] for step in result['steps']),detail
call(f'/inspection-jobs/{j["id"]}/pause',{})
print(json.dumps({'projectId':p,'jobId':j['id'],'manualRunStatus':r['status'],'runs':[(x['id'],x['triggerType'],x['status']) for x in allruns['items']]},ensure_ascii=False))
server.shutdown()
foreign_server.shutdown()
