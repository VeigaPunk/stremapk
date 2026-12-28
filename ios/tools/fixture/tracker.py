"""A small HTTP BitTorrent tracker for tests: remembers who announced, answers with them."""
import sys
import threading
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from urllib.parse import unquote_to_bytes

PEERS = {}
LOCK = threading.Lock()


def fields(query):
    return {key: unquote_to_bytes(value) for key, _, value in (part.partition("=") for part in query.split("&"))}


class Tracker(BaseHTTPRequestHandler):
    def do_GET(self):
        path, _, query = self.path.partition("?")
        got = fields(query)
        if path != "/announce" or "info_hash" not in got or "port" not in got:
            self.send_error(404)
            return
        with LOCK:
            peers = PEERS.setdefault(got["info_hash"], set())
            if got.get("event") == b"stopped":
                peers.discard(int(got["port"]))
            else:
                peers.add(int(got["port"]))
            # Not the asker: an engine keeps one peer for each address, and here all share one.
            packed = b"".join(b"\x7f\x00\x00\x01" + port.to_bytes(2, "big") for port in peers if port != int(got["port"]))
        body = b"d8:intervali2e12:min intervali1e5:peers%d:%be" % (len(packed), packed)
        self.send_response(200)
        self.send_header("Content-Length", str(len(body)))
        self.end_headers()
        self.wfile.write(body)

    def log_message(self, *args):
        pass


def serve(port):
    server = ThreadingHTTPServer(("127.0.0.1", port), Tracker)
    threading.Thread(target=server.serve_forever, daemon=True).start()
    return server


if __name__ == "__main__":
    ThreadingHTTPServer(("127.0.0.1", int(sys.argv[1])), Tracker).serve_forever()
