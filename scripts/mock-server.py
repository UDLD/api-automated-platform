#!/usr/bin/env python3
"""A local deterministic endpoint for the sample scenario, never a production service."""
import json
from http.server import BaseHTTPRequestHandler, HTTPServer
class Handler(BaseHTTPRequestHandler):
    def do_GET(self):
        self.send_response(200)
        self.send_header('Content-Type', 'application/json')
        self.end_headers()
        self.wfile.write(json.dumps({'data': {'token': 'test-secret-token', 'items': [1, 2, 3], 'status': 'PAID'}}).encode())
if __name__ == '__main__':
    print('Sample API listening at http://127.0.0.1:19090/status')
    HTTPServer(('127.0.0.1', 19090), Handler).serve_forever()
