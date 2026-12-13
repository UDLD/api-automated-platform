#!/usr/bin/env python3
"""API Flow session/CSRF client. Credentials come only from environment variables."""
import argparse
import http.cookiejar
import json
import os
from pathlib import Path
import re
import sys
import time
import urllib.error
import urllib.parse
import urllib.request


class Client:
    def __init__(self, base_url, username, password, timeout=20):
        base = urllib.parse.urlsplit(base_url)
        if base.scheme not in ('http', 'https') or not base.hostname or base.username or base.password or base.query or base.fragment:
            raise ValueError('APIFLOW_BASE_URL must be an HTTP(S) API base without credentials/query/fragment')
        self.base = base_url.rstrip('/')
        self.timeout = timeout
        self.password = password
        self.csrf = None
        self.opener = urllib.request.build_opener(urllib.request.HTTPCookieProcessor(http.cookiejar.CookieJar()))
        self.csrf = self.request('GET', '/csrf')
        form = urllib.parse.urlencode({'username': username, 'password': password}).encode()
        self._send('POST', '/login', form, 'application/x-www-form-urlencoded')
        self.csrf = self.request('GET', '/csrf')

    def _send(self, method, path, data=None, content_type='application/json', key=None, timeout=None):
        parsed = urllib.parse.urlsplit(path)
        if not path.startswith('/') or path.startswith('//') or parsed.scheme or parsed.netloc or parsed.fragment or '..' in parsed.path.split('/'):
            raise ValueError('Use a relative API path such as /projects, not a URL or parent path')
        headers = {'Accept': 'application/json', 'Content-Type': content_type}
        if self.csrf and method not in ('GET', 'HEAD', 'OPTIONS'):
            headers[self.csrf['headerName']] = self.csrf['token']
        if key:
            headers['Idempotency-Key'] = key
        request = urllib.request.Request(self.base + path, data=data, headers=headers, method=method)
        try:
            with self.opener.open(request, timeout=timeout or self.timeout) as response:
                body = response.read()
                return json.loads(body) if body else None
        except urllib.error.HTTPError as error:
            message = f'HTTP {error.code}'
            if path != '/login':
                try:
                    detail = json.loads(error.read()).get('message', '')
                    if detail:
                        message += ': ' + str(detail)[:500]
                except (ValueError, AttributeError):
                    pass
            if error.code == 401:
                message += '; check APIFLOW_USERNAME/APIFLOW_PASSWORD and account status'
            raise RuntimeError(message.replace(self.password, '******')) from None
        except (urllib.error.URLError, TimeoutError, OSError):
            raise RuntimeError('Network request failed/timed out. Do not automatically retry writes; first check whether the operation was accepted.') from None

    def request(self, method, path, body=None, key=None, timeout=None):
        data = json.dumps(body, ensure_ascii=False).encode() if body is not None else (b'{}' if method in ('POST', 'PUT', 'PATCH') else None)
        return self._send(method, path, data, key=key, timeout=timeout)

    def wait(self, run_id, timeout):
        deadline = time.monotonic() + timeout
        while True:
            remaining = deadline - time.monotonic()
            if remaining <= 0:
                raise TimeoutError(f'Waiting stopped; runId={run_id} was NOT canceled. Continue GET /runs/{run_id}; do not submit a duplicate run.')
            result = self.request('GET', f'/runs/{run_id}', timeout=min(self.timeout, remaining))
            if result['status'] not in ('QUEUED', 'RUNNING'):
                return result
            time.sleep(min(0.5, max(0, deadline-time.monotonic())))


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('method', choices=['GET', 'POST', 'PUT', 'PATCH', 'DELETE'])
    parser.add_argument('path')
    parser.add_argument('--base-url', default=os.environ.get('APIFLOW_BASE_URL', 'http://127.0.0.1:18080/api/v1'))
    parser.add_argument('--body-file', type=Path)
    parser.add_argument('--idempotency-key')
    parser.add_argument('--wait', action='store_true')
    parser.add_argument('--timeout', type=float, default=180, help='Maximum result-wait seconds; does not cancel the server run')
    args = parser.parse_args()
    password = os.environ.get('APIFLOW_PASSWORD')
    if not password:
        parser.error('Set APIFLOW_PASSWORD in the environment; do not pass a password on the command line')
    if args.timeout <= 0:
        parser.error('--timeout must be positive')
    if args.wait and not ((args.method == 'GET' and re.fullmatch(r'/runs/\d+', args.path)) or (args.method == 'POST' and re.fullmatch(r'/(?:simple-cases/\d+/runs|scenarios/\d+/runs|inspection-jobs/\d+/runs|runs/\d+/rerun)', args.path))):
        parser.error('--wait supports only GET /runs/{id} or POST run creation/rerun paths')
    body = json.loads(args.body_file.read_text()) if args.body_file else None
    if body is not None and args.method == 'GET':
        parser.error('GET requests do not accept --body-file')
    client = Client(args.base_url, os.environ.get('APIFLOW_USERNAME', 'admin'), password)
    result = client.request(args.method, args.path, body, args.idempotency_key)
    if args.wait:
        run_id = result['id']
        print(json.dumps({'acceptedRunId': run_id, 'status': result['status']}), file=sys.stderr, flush=True)
        result = client.wait(run_id, args.timeout)
    print(json.dumps(result, ensure_ascii=False, indent=2))
    return 2 if args.wait and result['status'] != 'PASSED' else 0


if __name__ == '__main__':
    try:
        sys.exit(main())
    except (ValueError, OSError, RuntimeError, TimeoutError, KeyError) as error:
        print(str(error), file=sys.stderr)
        sys.exit(1)
