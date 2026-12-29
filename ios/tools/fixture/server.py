"""What the simulator tests talk to: a Stremio addon, its videos, a source that wants request
headers, and (on the next port) a BitTorrent tracker.

    server.py PORT MEDIA_DIR [INFO_HASH]

MEDIA_DIR holds reel.mkv, reel.mp4 and hls/index.m3u8 (made by tools/make-media.sh).
"""
import json
import mimetypes
import os
import re
import sys
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer

import tracker

PORT, MEDIA = int(sys.argv[1]), os.path.realpath(sys.argv[2])
HASH = sys.argv[3] if len(sys.argv) > 3 else None
HOST = os.environ.get("FIXTURE_HOST", "127.0.0.1")
BASE = f"http://{HOST}:{PORT}"
BIG = bytes(3_000_000)
REFERER = "https://good.example/"

META = {
    "id": "reel1", "type": "movie", "name": "Test Reel", "poster": f"{BASE}/media/poster.png", "posterShape": "poster",
    "background": f"{BASE}/media/poster.png", "releaseInfo": "2026", "runtime": "1 min",
    "description": "Colour bars with a clock, two sound tracks and subtitles.",
}


def streams():
    asks = {"notWebReady": True, "proxyHeaders": {"request": {"Referer": REFERER, "X-Pass": "yes"}}}
    out = [
        {"name": "Direct", "title": "MKV, two languages", "url": f"{BASE}/media/reel.mkv",
         "subtitles": [{"id": "s1", "lang": "spa", "url": f"{BASE}/media/outside.srt"}, {"id": "s2", "lang": "fra", "url": f"{BASE}/media/none.srt"}]},
        {"name": "Playlist", "title": "HLS", "url": f"{BASE}/media/hls/index.m3u8"},
        {"name": "Headers", "title": "Wants a Referer", "url": f"{BASE}/guarded/reel.mp4", "behaviorHints": asks},
        {"name": "Missing", "title": "Answers 404", "url": f"{BASE}/media/none.mkv"},
    ]
    if HASH:
        out.append({"name": "Torrent", "title": "From one peer", "infoHash": HASH, "fileIdx": 0,
                    "sources": [f"tracker:http://127.0.0.1:{PORT + 1}/announce"]})
    return out


class Handler(BaseHTTPRequestHandler):
    protocol_version = "HTTP/1.1"

    def answer(self, code, kind, body, extra=()):
        self.send_response(code)
        self.send_header("Content-Type", kind)
        self.send_header("Content-Length", str(len(body)))
        self.send_header("Access-Control-Allow-Origin", "*")
        self.send_header("Access-Control-Allow-Headers", "*")
        for name, value in extra:
            self.send_header(name, value)
        self.end_headers()
        if self.command != "HEAD":
            self.wfile.write(body)

    def ranged(self, kind, data):
        wanted = re.fullmatch(r"bytes=(\d+)-(\d*)", self.headers.get("Range", ""))
        if not wanted:
            return self.answer(200, kind, data, [("Accept-Ranges", "bytes")])
        first = int(wanted[1])
        last = min(int(wanted[2] or len(data) - 1), len(data) - 1)
        if first > last:
            return self.answer(416, "text/plain", b"", [("Content-Range", f"bytes */{len(data)}")])
        self.answer(206, kind, data[first:last + 1], [("Accept-Ranges", "bytes"), ("Content-Range", f"bytes {first}-{last}/{len(data)}")])

    def file(self, name):
        path = os.path.realpath(os.path.join(MEDIA, name))
        if not path.startswith(MEDIA + os.sep) or not os.path.isfile(path):
            return self.answer(404, "text/plain", b"not here")
        kinds = {".m3u8": "application/vnd.apple.mpegurl", ".ts": "video/mp2t", ".mkv": "video/x-matroska", ".srt": "application/x-subrip"}
        kind = kinds.get(os.path.splitext(path)[1]) or mimetypes.guess_type(path)[0] or "application/octet-stream"
        with open(path, "rb") as source:
            self.ranged(kind, source.read())

    def do_OPTIONS(self):
        self.answer(200, "text/plain", b"")

    def do_HEAD(self):
        self.do_GET()

    def do_GET(self):
        path = self.path.split("?")[0]
        allowed = self.headers.get("Referer") == REFERER and self.headers.get("X-Pass") == "yes"
        if path == "/manifest.json":
            body = {"id": "test.stremapk.reel", "version": "1.0.0", "name": "Test Reels", "description": "Streams for the simulator tests.",
                    "types": ["movie"], "resources": ["catalog", "meta", "stream"], "idPrefixes": ["reel"],
                    "catalogs": [{"type": "movie", "id": "reels", "name": "Reels"}]}
        elif path == "/catalog/movie/reels.json":
            body = {"metas": [META]}
        elif path.startswith("/meta/movie/"):
            body = {"meta": META}
        elif path.startswith("/stream/movie/"):
            body = {"streams": streams()}
        elif path.startswith("/media/"):
            return self.file(path[7:])
        elif path == "/away":
            return self.answer(302, "text/plain", b"", [("Location", f"http://127.0.0.1:{PORT}/seen")])
        elif path == "/seen":
            text = f"referer={self.headers.get('Referer')} pass={self.headers.get('X-Pass')}"
            return self.answer(200, "text/plain", text.encode())
        elif not allowed:
            return self.answer(403, "text/plain", b"headers wanted")
        elif path == "/file.bin":
            return self.ranged("application/octet-stream", BIG)
        elif path == "/list.m3u8":
            return self.answer(200, "application/vnd.apple.mpegurl", b"#EXTM3U\n#EXTINF:4,\nfile.bin")
        elif path.startswith("/guarded/"):
            return self.file(path[9:])
        else:
            return self.answer(404, "text/plain", b"not here")
        self.answer(200, "application/json", json.dumps(body).encode())

    def log_message(self, form, *args):
        sys.stderr.write("fixture: " + form % args + "\n")


if __name__ == "__main__":
    tracker.serve(PORT + 1)
    ThreadingHTTPServer(("", PORT), Handler).serve_forever()
