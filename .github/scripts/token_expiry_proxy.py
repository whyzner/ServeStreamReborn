#!/usr/bin/env python3
"""A stand-in for a broadcaster API whose stream addresses expire (SBS style).

GET /api/live            -> one line of text (labelled text/html like SBS): the
                            stream address with a new token in its path.
GET /t/<token>/<file>    -> EBS FM's public HLS files (playlist, chunk lists,
                            segments), but 403 once the token is older than TTL.

The emulator reaches this host as 10.0.2.2. Every request is logged as one
JSON line, so the check can see how often the app asked the API again and
whether audio segments kept coming after each token expired.
"""
import json, secrets, sys, threading, time, urllib.request
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer

PORT = int(sys.argv[1]) if len(sys.argv) > 1 else 8765
TTL = float(sys.argv[2]) if len(sys.argv) > 2 else 60.0
LOG = sys.argv[3] if len(sys.argv) > 3 else 'token-proxy.log'
UPSTREAM = 'https://ebsonair.ebs.co.kr/fmradiofamilypc/familypc1m/'

tokens = {}
lock = threading.Lock()


def log(**kw):
    kw['t'] = round(time.time(), 2)
    with lock, open(LOG, 'a') as f:
        f.write(json.dumps(kw) + '\n')


class Handler(BaseHTTPRequestHandler):
    def log_message(self, *args):
        pass

    def reply(self, code, body=b'', ctype='text/plain'):
        self.send_response(code)
        self.send_header('Content-Type', ctype)
        self.send_header('Content-Length', str(len(body)))
        self.end_headers()
        self.wfile.write(body)

    def do_GET(self):
        path, _, query = self.path.partition('?')
        if path == '/api/live':
            tok = secrets.token_hex(8)
            with lock:
                tokens[tok] = time.time()
            log(kind='api', token=tok)
            host = self.headers.get('Host', '10.0.2.2:%d' % PORT)
            self.reply(200, ('http://%s/t/%s/playlist.m3u8\n' % (host, tok)).encode(),
                       'text/html;charset=UTF-8')
            return
        parts = path.split('/', 3)
        if len(parts) == 4 and parts[1] == 't':
            tok, name = parts[2], parts[3]
            issued = tokens.get(tok)
            if issued is None or time.time() - issued > TTL:
                log(kind='expired', token=tok, file=name)
                self.reply(403, b'token expired')
                return
            try:
                url = UPSTREAM + name + ('?' + query if query else '')
                with urllib.request.urlopen(url, timeout=15) as r:
                    body = r.read()
                    ctype = r.headers.get('Content-Type', 'application/octet-stream')
                log(kind='segment' if not name.endswith('.m3u8') else 'playlist',
                    token=tok, file=name, size=len(body))
                self.reply(200, body, ctype)
            except Exception as e:
                log(kind='upstream_error', file=name, error=str(e))
                self.reply(502, b'upstream error')
            return
        self.reply(404, b'not found')


if __name__ == '__main__':
    ThreadingHTTPServer(('0.0.0.0', PORT), Handler).serve_forever()
