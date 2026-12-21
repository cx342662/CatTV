import hashlib
import json
import os
import secrets
import ssl
import subprocess
import tempfile
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer

profile = secrets.token_hex(32)
token = secrets.token_hex(32)
site = hashlib.sha256(b"source-0").hexdigest()
playlist = secrets.token_hex(32)
segment = secrets.token_hex(32)
media = f"cattv-media://{profile}/"


class Handler(BaseHTTPRequestHandler):
    def log_message(self, *args):
        pass

    def output(self, body, mime="application/json", status=200):
        if isinstance(body, dict):
            body = json.dumps(body).encode()
        self.send_response(status)
        self.send_header("Content-Type", mime)
        self.send_header("Content-Length", str(len(body)))
        self.end_headers()
        self.wfile.write(body)

    def authorized(self):
        if self.headers.get("Authorization") == "Bearer " + token:
            return True
        self.output(b"", status=401)
        return False

    def do_GET(self):
        if not self.authorized():
            return
        if self.path == "/v1/sites":
            sites = [dict(id=hashlib.sha256(f"source-{n}".encode()).hexdigest(), name=f"test-{n}", searchable=1, timeout=20) for n in range(98)]
            self.output(dict(profile=profile, sites=sites, version=1))
        elif self.path == "/v1/media/" + playlist:
            self.output(("#EXTM3U\n#EXTINF:5,\n" + media + segment + "\n#EXT-X-ENDLIST\n").encode(), "application/vnd.apple.mpegurl")
        elif self.path == "/v1/media/" + segment:
            self.output(b"segment", "video/mp2t")
        else:
            self.output(b"", status=404)

    def do_POST(self):
        if not self.authorized():
            return
        if self.path != "/v1/vod/" + site:
            return self.output(b"", status=404)
        params = json.loads(self.rfile.read(int(self.headers["Content-Length"])))
        if params.get("play") == "opaque" and params.get("flag") == "Main":
            return self.output(dict(url=media + playlist, parse=0))
        kind = params.get("wd") or params.get("t") or params.get("ids") or "home"
        self.output(dict(list=[dict(vod_name=kind, vod_id="abc", vod_play_from="Main", vod_play_url="A$opaque")]))


with tempfile.TemporaryDirectory() as folder:
    cert = os.path.join(folder, "cert.pem")
    key = os.path.join(folder, "key.pem")
    conf = os.path.join(folder, "test.cnf")
    with open(conf, "w") as file:
        file.write("[req]\nprompt=no\ndistinguished_name=dn\nx509_extensions=server\n[dn]\nCN=127.0.0.1\n[server]\nsubjectAltName=IP:127.0.0.1\n")
    subprocess.run(["openssl", "req", "-new", "-x509", "-nodes", "-newkey", "rsa:2048", "-keyout", key,
                    "-out", cert, "-days", "1", "-config", conf], check=True, stderr=subprocess.DEVNULL)
    with open(cert) as file:
        pin = hashlib.sha256(ssl.PEM_cert_to_DER_cert(file.read())).hexdigest()
    server = ThreadingHTTPServer(("127.0.0.1", 0), Handler)
    context = ssl.SSLContext(ssl.PROTOCOL_TLS_SERVER)
    context.load_cert_chain(cert, key)
    server.socket = context.wrap_socket(server.socket, server_side=True)
    print(f"cattv-pair://127.0.0.1:{server.server_port}/{pin}/{token}", flush=True)
    server.serve_forever()
