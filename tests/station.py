#!/usr/bin/env python3
"""A radio station that goes on by the clock, with faults on demand.

    station.py <port> <media folder> <log> [certificate and key]

With a certificate it can also be heard through https, on the port that is 500 higher.

/ice/<file>        Icecast: live at the position of the clock, a burst of 4 s at first, no length
/mute/<file>       the same without the icy headers
/title/<file>      the same with titles (icy-metaint)
/loop/<file>       the same without end, for tests that take long: the others stop after five minutes
/hls/<kind>        HLS: a master list, then five segments of 2 s (ts, fmp4, packed)
/api/<kind>        SBS and MBC: one line of text/html with the address and a new token
/json/<kind>       KBS: JSON with several addresses
/pls/<file> /m3u/<file> /asx/<file> /xspf/<file>   a playlist whose first entry is dead
/file/<file>       an ordinary file with a length; /nolen/<file> without one
/page /code/<n>    a web page; an HTTP error
/moved/<path>      a redirect
rtsp://.../rtsp/<file>   MP3 in RTP, inside the connection or by UDP
mms://.../mms/<file>     Windows Media (ASF) over HTTP, as a Windows Media server broadcasts it
/ctl?...           ttl=S token life; down=S nobody answers for S s; fail=N the next N lists fail;
                   drop=1 cut every stream; stall=S send nothing for S s; pace=X faster or slower
                   than the clock; burst=S; end=1 the HLS broadcast ends; lose=N the next N segments
                   are gone; swap=<file> /ice/ sends this file from now on; http=CODE for fail;
                   late=S the HLS list comes from a server that is S s behind the others;
                   slow=S every HLS segment takes S s to come, as from far away;
                   udp=1 rtsp only by UDP; udp=2 by UDP, and nothing of it arrives"""
import os
import secrets
import socket
import ssl
import struct
import sys
import threading
import time
import urllib.parse
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer

PORT, ROOT = int(sys.argv[1]), sys.argv[2]
LOG = open(sys.argv[3], 'w', buffering=1)
T0 = time.time() - 30
S = dict(ttl=1e9, down=0.0, fail=0, http=503, wave=0, end=0, stall=0.0, pace=1.0, burst=4.0, lose=0, swap='', skew=0.0, skew_at=T0, late=0.0, slow=0.0, udp=0)
TYPES = dict(mp3='audio/mpeg', mp2='audio/mpeg', aac='audio/aac', ogg='application/ogg', opus='audio/ogg', flac='audio/flac', wma='video/x-ms-asf')
TITLES = ['첫 번째 노래 - 가수', 'Second song', '세 번째 노래']
tokens, lock, SEG = {}, threading.Lock(), {}

for kind in ('ts', 'fmp4', 'packed'):
    p = os.path.join(ROOT, kind, 'all.m3u8')
    if os.path.exists(p):
        out, t, d = [], 0.0, None
        for l in open(p):
            if l.startswith('#EXTINF:'):
                d = float(l[8:].split(',')[0])
            elif l.strip() and not l.startswith('#'):
                out.append((t, d, l.strip())); t += d
        SEG[kind] = out


def log(*a):
    LOG.write('%.2f %s\n' % (time.time() - T0 - 30, ' '.join(map(str, a))))


def clock():
    """The position of the broadcast: with pace != 1 its clock is not ours."""
    now = time.time()
    return S['skew_at'] - T0 + S['skew'] + (now - S['skew_at']) * S['pace']


def pages(data):
    """Ogg: [(start, time or None)]"""
    out, i, rate = [], 0, 48000
    while i + 27 <= len(data) and data[i:i + 4] == b'OggS':
        gran = struct.unpack('<q', data[i + 6:i + 14])[0]; n = data[i + 26]
        size = 27 + n + sum(data[i + 27:i + 27 + n]); out.append((i, gran / rate)); i += size
    return out


class H(BaseHTTPRequestHandler):
    protocol_version = 'HTTP/1.1'

    def log_message(self, *a):
        pass

    def text(self, body, ctype='text/plain', code=200, more=()):
        b = body.encode() if isinstance(body, str) else body
        self.send_response(code); self.send_header('Content-Type', ctype); self.send_header('Content-Length', str(len(b)))
        for k, v in more:
            self.send_header(k, v)
        self.end_headers(); self.wfile.write(b)

    def handle(self):
        plain = not isinstance(self.connection, ssl.SSLSocket)
        try:
            if plain and b' rtsp://' in self.connection.recv(16, socket.MSG_PEEK):
                return self.rtsp()
            super().handle()
        except OSError:
            log('client left')

    def rtsp(self):
        """OPTIONS, DESCRIBE, SETUP, PLAY; then one frame of MP3 in each packet (RFC 2250)."""
        ports = None; udp = []; wave = S['wave']; busy = threading.Lock()
        if time.time() < S['down']:
            log('down rtsp'); return self.connection.shutdown(socket.SHUT_RDWR)

        def put(channel, packet):
            if ports is None:
                with busy:
                    self.connection.sendall(b'$' + struct.pack('>BH', channel, len(packet)) + packet)
            elif S['udp'] != 2:
                udp[channel].sendto(packet, ('127.0.0.1', ports[channel]))

        def play(data):
            frames, i = [], 0
            while i + 4 <= len(data):
                h = struct.unpack('>I', data[i:i + 4])[0]
                if h >> 21 != 0x7ff: i += 1; continue
                rate = (44100, 48000, 32000)[h >> 10 & 3]
                size = 144000 * (0, 32, 40, 48, 56, 64, 80, 96, 112, 128, 160, 192, 224, 256, 320)[h >> 12 & 15] // rate + (h >> 9 & 1)
                frames.append(data[i:i + size]); i += size
            each = 1152 / rate; first = k = int((clock() - S['burst']) / each); n = 0
            log('rtsp live from %.1f s' % (k * each))
            try:
                while S['wave'] == wave:
                    while (k + 1) * each <= clock() and time.time() >= S['stall']:
                        t = round((k - first) * each * 90000) & 0xffffffff
                        if n % 200 == 0:
                            now = time.time() + 2208988800
                            put(1, struct.pack('>IIIIIII', 0x80c80006, 0x12345678, int(now), int(now % 1 * 2 ** 32), t, n, n * 400 & 0xffffffff))
                        put(0, struct.pack('>BBHII', 0x80, 14, n & 0xffff, t, 0x12345678) + bytes(4) + frames[k]); k += 1; n += 1
                    time.sleep(0.02)
                log('rtsp cut'); self.connection.shutdown(socket.SHUT_RDWR)
            except OSError:
                log('rtsp client left')
        name = None
        while True:
            c = self.rfile.read(1)
            if not c: return
            if c == b'$':                       # what the listener reports
                self.rfile.read(struct.unpack('>BH', self.rfile.read(3))[1]); continue
            head = c + self.rfile.readline(); more = []
            while True:
                l = self.rfile.readline()
                if l in (b'\r\n', b''): break
                more.append(l.decode())
            get = lambda what: next((l.split(':', 1)[1].strip() for l in more if l.lower().startswith(what)), '')
            verb, url = head.decode().split(' ')[:2]; log(verb, url, get('transport')); code, out, body = '200 OK', '', ''
            if verb == 'DESCRIBE':
                name = os.path.basename(urllib.parse.urlparse(url)._replace(fragment='').path)
                if '#' in url or not os.path.isfile(os.path.join(ROOT, name)):
                    code = '404 Not Found'
                else:
                    body = 'v=0\r\no=- 1 1 IN IP4 127.0.0.1\r\ns=Test\r\nc=IN IP4 0.0.0.0\r\nt=0 0\r\na=control:*\r\na=range:npt=now-\r\nm=audio 0 RTP/AVP 14\r\na=control:track1\r\n'
                    out = 'Content-Base: %s/\r\nContent-Type: application/sdp\r\nContent-Length: %d\r\n' % (url, len(body))
            elif verb == 'SETUP':
                if 'interleaved' in get('transport'):
                    if S['udp']: code = '461 Unsupported Transport'
                    else: out = 'Transport: RTP/AVP/TCP;unicast;interleaved=0-1\r\nSession: 1;timeout=60\r\n'
                else:
                    ports = [int(x) for x in get('transport').split('client_port=')[1].split(';')[0].split('-')]
                    udp = [socket.socket(socket.AF_INET, socket.SOCK_DGRAM) for _ in range(2)]
                    for u in udp: u.bind(('127.0.0.1', 0))
                    out = 'Transport: RTP/AVP/UDP;unicast;client_port=%d-%d;server_port=%d-%d\r\nSession: 1;timeout=60\r\n' % (*ports, *[u.getsockname()[1] for u in udp])
            elif verb == 'OPTIONS':
                out = 'Public: OPTIONS, DESCRIBE, SETUP, TEARDOWN, PLAY\r\n'
            with busy:
                self.connection.sendall(('RTSP/1.0 %s\r\nCSeq: %s\r\n%s\r\n%s' % (code, get('cseq:'), out, body)).encode())
            if verb == 'TEARDOWN': return
            if verb == 'PLAY':
                threading.Thread(target=play, args=(open(os.path.join(ROOT, name), 'rb').read(),), daemon=True).start()

    def do_GET(self):
        try:
            self.answer()
        except OSError:
            log('client left', self.path)

    def answer(self):
        u = urllib.parse.urlparse(self.path); p = u.path.strip('/').split('/'); here = '%s://%s' % ('https' if isinstance(self.connection, ssl.SSLSocket) else 'http', self.headers['Host'])
        if p[0] == 'ctl':
            for k, v in urllib.parse.parse_qsl(u.query):
                if k == 'down': S['down'] = time.time() + float(v); S['wave'] += 1
                elif k == 'drop': S['wave'] += 1
                elif k == 'stall': S['stall'] = time.time() + float(v)
                elif k == 'pace': S['skew'] = clock() - (time.time() - T0); S['skew_at'] = time.time(); S['pace'] = float(v)
                elif k == 'swap': S['swap'] = v; S['wave'] += 1
                else: S[k] = float(v)
            log('ctl', u.query); return self.text('ok')
        if time.time() < S['down']:
            log('down', u.path); self.close_connection = True
            return self.connection.shutdown(socket.SHUT_RDWR)
        log(u.path, self.headers.get('Range') or '')
        if p[0] in ('api', 'json'):
            tok = secrets.token_hex(4); tokens[tok] = time.time(); a = '%s/t/%s/%s/playlist.m3u8' % (here, tok, p[1])
            if p[0] == 'api':
                return self.text(a + '\n', 'text/html;charset=UTF-8')
            return self.text('{"channel_item":[{"home":"https:\\/\\/www.example.com\\/","service_url":"%s"}]}' % a.replace('/', '\\/'), 'application/json')
        if p[0] == 'moved':
            return self.text('', code=302, more=[('Location', '/' + '/'.join(p[1:]))])
        if p[0] == 'page':
            return self.text('<!DOCTYPE html><html><body><a href="http://example.com/live.mp3">Listen</a></body></html>', 'text/html')
        if p[0] == 'code':
            return self.text('no', code=int(p[1]))
        if p[0] == 'mms' and 'NSPlayer' not in self.headers.get('User-Agent', ''):
            return self.text('no', code=400)
        if p[0] in ('pls', 'm3u', 'asx', 'xspf'):
            dead, good = 'http://127.0.0.1:1/dead.mp3', '%s/ice/%s' % (here, p[1])
            if p[0] == 'pls': return self.text('[playlist]\r\nNumberOfEntries=2\r\nFile1=%s\r\nTitle1=x\r\nFile2=%s\r\nVersion=2\r\n' % (dead, good), 'audio/x-scpls')
            if p[0] == 'm3u': return self.text('#EXTM3U\r\n#EXTINF:-1,Radio\r\n%s\r\n#EXTINF:-1,Radio\r\n../ice/%s\r\n' % (dead, p[1]), 'audio/x-mpegurl')
            if p[0] == 'asx': return self.text('<ASX version="3.0"><Entry><REF HREF="%s"/></Entry><entry><ref href=\'%s?a=1&amp;b=2\' /></entry></ASX>' % (dead, good), 'video/x-ms-asf')
            return self.text('<?xml version="1.0"?><playlist version="1" xmlns="http://xspf.org/ns/0/"><trackList><track><location>%s</location></track><track><location>%s</location></track></trackList></playlist>' % (dead, good), 'application/xspf+xml')
        if p[0] in ('hls', 't'):
            return self.hls(p, here)
        name = os.path.basename(S['swap'] or p[-1]) if p[0] in ('ice', 'mute', 'title', 'loop') else os.path.basename(p[-1])
        f = os.path.join(ROOT, name)
        if not os.path.isfile(f):
            return self.text('no', code=404)
        data = open(f, 'rb').read(); ctype = TYPES[f.rsplit('.', 1)[-1]]
        if p[0] == 'file':
            r = self.headers.get('Range')
            if r and r.startswith('bytes='):
                a = int(r[6:].split('-')[0]); b = data[a:]
                return self.text(b, ctype, 206, [('Content-Range', 'bytes %d-%d/%d' % (a, len(data) - 1, len(data))), ('Accept-Ranges', 'bytes')])
            return self.text(data, ctype, more=[('Accept-Ranges', 'bytes')])
        self.close_connection = True
        if p[0] == 'mms':
            return self.mms(data)
        if p[0] == 'nolen':
            self.send_response(200); self.send_header('Content-Type', ctype); self.send_header('Connection', 'close'); self.end_headers()
            self.wfile.write(data); return log('nolen sent')
        self.live(p[0], data, ctype)

    def hls(self, p, here):
        if p[0] == 'hls':
            tok, kind, name = 'free', p[1], 'playlist.m3u8'
        else:
            tok, kind, name = p[1:4]
        if tok != 'free' and time.time() - tokens.get(tok, 0) > S['ttl']:
            return self.text('token expired', code=403)
        if name == 'playlist.m3u8':
            return self.text('#EXTM3U\n#EXT-X-VERSION:3\n#EXT-X-STREAM-INF:BANDWIDTH=98000,CODECS="mp4a.40.2"\n%s/t/%s/%s/chunks.m3u8\n' % (here, tok, kind), 'application/vnd.apple.mpegurl')
        if name == 'chunks.m3u8':
            with lock:
                if S['fail'] > 0:
                    S['fail'] -= 1; return self.text('busy', code=int(S['http']))
            now = clock() - S['late']
            segs = [(i, s) for i, s in enumerate(SEG[kind]) if s[0] + s[1] <= now][-5:]
            b = '#EXTM3U\n#EXT-X-VERSION:6\n#EXT-X-TARGETDURATION:3\n#EXT-X-MEDIA-SEQUENCE:%d\n' % segs[0][0]
            if kind == 'fmp4':
                b += '#EXT-X-MAP:URI="init.mp4"\n'
            b += ''.join('#EXTINF:%.3f,\n%s\n' % (s[1], s[2]) for _, s in segs)
            return self.text(b + ('#EXT-X-ENDLIST\n' if S['end'] else ''), 'application/vnd.apple.mpegurl')
        f = os.path.join(ROOT, kind, os.path.basename(name))
        with lock:
            if S['lose'] > 0 and name != 'init.mp4':
                S['lose'] -= 1; return self.text('no', code=404)
        if not os.path.isfile(f):
            return self.text('no', code=404)
        time.sleep(S['slow'])
        self.text(open(f, 'rb').read(), 'video/mp2t' if name.endswith('ts') else 'audio/aac' if name.endswith('aac') else 'video/mp4')

    def mms(self, data):
        """[MS-WMSP]: who asks first gets the header alone; who says "xPlayStrm=1" the header and then the packets, by the clock."""
        size = struct.unpack('<Q', data[16:24])[0] + 50             # the header, and the beginning of the object with the packets
        head = bytearray(data[:size]); i = head.index(bytes.fromhex('a1dcab8c47a9cf118ee400c00c205365'))
        packet = struct.unpack('<I', head[i + 92:i + 96])[0]
        head[i + 56:i + 80] = bytes(24); head[i + 88:i + 92] = struct.pack('<I', 9)     # a broadcast: no length
        chunk = lambda kind, n, body, flags: b'$' + kind + struct.pack('<HIBBH', len(body) + 8, n, 0, flags, len(body) + 8) + body
        plays = any('xPlayStrm=1' in v for v in self.headers.get_all('Pragma', []))
        self.send_response(200)
        self.send_header('Content-Type', 'application/x-mms-framed' if plays else 'application/vnd.ms.wms-hdr.asfv1')
        self.send_header('Cache-Control', 'no-cache')
        self.send_header('Pragma', 'no-cache, client-id=3320437311, features="broadcast,playlist"')
        self.send_header('Connection', 'close'); self.end_headers()
        self.wfile.write(chunk(b'H', 0, bytes(head), 12))
        if not plays:
            return log('mms header')

        def when(b):                                    # the "send time" of a packet, in seconds
            j = 3 if b[0] & 0x80 else 0; kinds = b[j]; j += 2
            for k in (5, 1, 3): j += (0, 1, 2, 4)[kinds >> k & 3]      # its length, its number, its padding
            return struct.unpack('<I', b[j:j + 4])[0] / 1000
        body = [data[j:j + packet] for j in range(size, len(data) - packet + 1, packet)]; times = [when(b) for b in body]
        wave = S['wave']; start = clock() - S['burst']; k = next(n for n, t in enumerate(times) if t >= start); n = 0
        log('mms live from %.1f s' % times[k])
        while S['wave'] == wave:
            while k < len(body) and times[k] <= clock() and time.time() >= S['stall']:
                self.wfile.write(chunk(b'D', n, body[k], 0)); k += 1; n += 1
            time.sleep(0.02)
        if S['end']:
            self.wfile.write(b'$E' + struct.pack('<HI', 4, 0)); return log('mms ended')
        log('mms cut'); self.connection.shutdown(socket.SHUT_RDWR)

    def live(self, how, data, ctype):
        self.send_response(200); self.send_header('Content-Type', ctype)
        if how != 'mute':
            self.send_header('icy-name', 'Test'); self.send_header('icy-br', '128')
        every = 8000 if how == 'title' and self.headers.get('Icy-MetaData') == '1' else 0
        if every:
            self.send_header('icy-metaint', str(every))
        self.send_header('Connection', 'close'); self.end_headers()
        wave = S['wave']; start = clock() - S['burst']; ogg = pages(data) if data[:4] == b'OggS' else None
        if ogg:
            first = next(i for i, (_, t) in enumerate(ogg) if t > 0)
            self.wfile.write(data[:ogg[first][0]])
            k = next(i for i, (_, t) in enumerate(ogg) if i >= first and t >= start)
        else:
            head = 0
            if ctype == 'audio/flac' or 'asf' in ctype: # these begin with a header: send it, then go on from the start of the file
                start = 0.0; T = clock() - S['burst']
            rate = len(data) / 300.0; pos = int(start * rate)
        log('live from %.1f s' % start); sent = 0; last_title = None
        while S['wave'] == wave:
            if time.time() >= S['stall']:
                now = clock()
                if ogg:
                    end = k
                    while end < len(ogg) and ogg[end][1] <= now:
                        end += 1
                    out = data[ogg[k][0]:ogg[end][0]] if end > k else b''; k = end
                else:
                    end = int((now - (T if ctype == 'audio/flac' or 'asf' in ctype else 0)) * rate); out = data[pos:end] if how != 'loop' else b''
                    while how == 'loop' and pos < end:
                        a = pos % len(data); out += data[a:a + end - pos]; pos += min(end - pos, len(data) - a)
                    pos = max(pos, end)
                while every and out:
                    n = min(every - sent, len(out)); self.wfile.write(out[:n]); out = out[n:]; sent += n
                    if sent == every:
                        sent = 0; t = TITLES[int(clock() / 5) % 3]; m = b''
                        if t != last_title:
                            last_title = t; raw = ("StreamTitle='%s';" % t).encode('cp949'); m = raw + b'\0' * (-len(raw) % 16)
                        self.wfile.write(bytes([len(m) // 16]) + m)
                if out:
                    self.wfile.write(out)
            time.sleep(0.05)
        log('cut'); self.connection.shutdown(socket.SHUT_RDWR)


class Server(ThreadingHTTPServer):
    daemon_threads = True
    request_queue_size = 50


if len(sys.argv) > 4:
    c = ssl.SSLContext(ssl.PROTOCOL_TLS_SERVER); c.load_cert_chain(sys.argv[4])
    safe = Server(('127.0.0.1', PORT + 500), H)
    safe.socket = c.wrap_socket(safe.socket, server_side=True)
    threading.Thread(target=safe.serve_forever, daemon=True).start()
Server(('127.0.0.1', PORT), H).serve_forever()
