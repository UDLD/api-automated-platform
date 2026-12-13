"""Offline HTTP fixture; never calls a real platform or target API."""
import json
import threading
import unittest
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from client import Client


class ClientTest(unittest.TestCase):
    def setUp(self):
        self.writes = []
        self.polls = 0
        owner = self
        class Handler(BaseHTTPRequestHandler):
            def log_message(self, *args): pass
            def reply(self, body, status=200, cookie=None):
                self.send_response(status)
                self.send_header('Content-Type', 'application/json')
                if cookie: self.send_header('Set-Cookie', cookie)
                self.end_headers()
                self.wfile.write(json.dumps(body).encode())
            def do_GET(self):
                logged = 'session=yes' in self.headers.get('Cookie', '')
                if self.path == '/csrf':
                    self.reply({'headerName':'X-XSRF-TOKEN','token':'after' if logged else 'before'})
                elif self.path == '/runs/123':
                    if not logged: return self.reply({}, 401)
                    owner.polls += 1
                    self.reply({'id':123,'status':'RUNNING' if owner.polls==1 else 'PASSED'})
                else: self.reply({'message':'mock failure'},400)
            def do_POST(self):
                body=self.rfile.read(int(self.headers.get('Content-Length','0')))
                token=self.headers.get('X-XSRF-TOKEN')
                if self.path == '/login':
                    if token!='before' or b'password=fixture-password' not in body: return self.reply({},403)
                    return self.reply({'ok':True},cookie='session=yes; Path=/')
                if token!='after' or 'session=yes' not in self.headers.get('Cookie',''): return self.reply({},403)
                owner.writes.append((self.path,self.headers.get('Idempotency-Key'),json.loads(body)))
                self.reply({'id':123,'status':'QUEUED'},202)
        self.server=ThreadingHTTPServer(('127.0.0.1',0),Handler)
        threading.Thread(target=self.server.serve_forever,daemon=True).start()
        self.client=Client(f'http://127.0.0.1:{self.server.server_port}','admin','fixture-password')
    def tearDown(self):
        self.server.shutdown();self.server.server_close()
    def test_csrf_rotation_cookie_idempotency_and_poll(self):
        created=self.client.request('POST','/inspection-jobs/5/runs',{'environmentCode':'Test'},key='logical-run-1')
        result=self.client.wait(created['id'],3)
        self.assertEqual(result['status'],'PASSED')
        self.assertEqual(self.writes,[('/inspection-jobs/5/runs','logical-run-1',{'environmentCode':'Test'})])
        self.assertEqual(self.polls,2)
    def test_timeout_does_not_repeat_or_cancel_writes(self):
        self.client.request('POST','/simple-cases/1/runs')
        with self.assertRaisesRegex(TimeoutError,'NOT canceled'): self.client.wait(123,0)
        self.assertEqual(len(self.writes),1)
    def test_rejects_external_request_paths(self):
        for path in ['https://other.test/api','//other.test/api','/../admin']:
            with self.assertRaises(ValueError): self.client.request('GET',path)

if __name__=='__main__': unittest.main()
