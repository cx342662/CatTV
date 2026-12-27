import argparse
import functools
import http.client
import http.server
import json
import pathlib
import re
import subprocess
import tempfile
import threading
import urllib.parse


def generate(root, run):
    run("-f lavfi -i testsrc2=size=640x360:rate=24 -f lavfi -i sine=frequency=440 "
        "-t 16 -c:v libx264 -preset veryfast -pix_fmt yuv420p -g 48 -keyint_min 48 -sc_threshold 0 "
        "-c:a aac -movflags +faststart demo.mp4")
    run("-i demo.mp4 -c copy -f hls -hls_time 2 -hls_playlist_type vod child.m3u8")
    run("-i demo.mp4 -c copy -f hls -hls_segment_type fmp4 -hls_time 2 -hls_playlist_type vod fragmented.m3u8")
    run("-i demo.mp4 -f lavfi -i sine=frequency=880 -t 16 -map 0:v -map 0:a -map 1:a "
        "-c:v copy -c:a aac -metadata:s:a:0 language=eng -metadata:s:a:1 language=zho dual.mkv")
    run("-i demo.mp4 -t 6 -vf format=yuv420p10le -c:v libx265 -preset ultrafast "
        "-x265-params log-level=error:pools=2 -tag:v hvc1 -c:a copy ten.mp4")
    run("-i demo.mp4 -t 6 -vf scale=3840:2160 -c:v libx264 -threads 4 -preset ultrafast "
        "-b:v 40M -minrate 40M -maxrate 40M -bufsize 80M -x264-params nal-hrd=cbr -c:a copy uhd.mp4")
    (root / "master.m3u8").write_text("#EXTM3U\n#EXT-X-STREAM-INF:BANDWIDTH=2000000\nchild.m3u8?variant=1\n", encoding="ascii")


class Service(http.server.BaseHTTPRequestHandler):
    def __init__(self, *args, root, **kwargs):
        self.root = root
        super().__init__(*args, **kwargs)

    def log_message(self, *args):
        pass

    def reply(self, code, content=b"", mime="text/plain", fields=None):
        self.send_response(code)
        self.send_header("Content-Type", mime)
        self.send_header("Content-Length", str(len(content)))
        for key, value in (fields or {}).items():
            self.send_header(key, value)
        self.end_headers()
        if self.command != "HEAD":
            try:
                self.wfile.write(content)
            except (BrokenPipeError, ConnectionResetError):
                pass

    def do_HEAD(self):
        self.do_GET()

    def do_GET(self):
        path = urllib.parse.urlsplit(self.path).path
        base = "http://%s:%s" % self.server.server_address
        if path == "/access.mp4":
            if self.headers.get("Referer") != base + "/entry":
                return self.reply(403)
            return self.reply(302, fields={"Location": "/private/demo.mp4", "Set-Cookie": "trial=ok; HttpOnly; Path=/private"})
        if path == "/private/demo.mp4":
            if "trial=ok" not in self.headers.get("Cookie", "") or self.headers.get("Referer") != base + "/entry":
                return self.reply(403)
            path = "/demo.mp4"
        if path == "/stream":
            return self.reply(200, b"\xef\xbb\xbf \r\n" + (self.root / "master.m3u8").read_bytes(), "text/plain")
        if path == "/config":
            body = {"sites": [{"name": "CatTV playback tests", "key": "matrix", "type": 1, "api": base + "/api",
                               "header": {"Referer": base + "/entry"}}]}
            return self.reply(200, json.dumps(body).encode(), "application/json")
        if path == "/api":
            entries = ["access.mp4", "demo.mp4", "master.m3u8", "stream", "fragmented.m3u8", "ten.mp4", "dual.mkv", "uhd.mp4"]
            items = [{"vod_id": s, "vod_name": s, "vod_play_from": "test", "vod_play_url": "Play$" + base + "/" + s} for s in entries]
            query = urllib.parse.parse_qs(urllib.parse.urlsplit(self.path).query)
            if "ids" in query:
                items = [item for item in items if item["vod_id"] in query["ids"]]
            return self.reply(200, json.dumps({"list": items}).encode(), "application/json")
        if not re.fullmatch(r"/[a-zA-Z0-9]+\.(mp4|mkv|m3u8|ts|m4s)", path):
            return self.reply(404)
        file = self.root / path[1:]
        if not file.is_file():
            return self.reply(404)
        size = file.stat().st_size
        request = self.headers.get("Range")
        fields = {"Accept-Ranges": "bytes"}
        start, end = 0, size - 1
        if request:
            match = re.fullmatch(r"bytes=(\d+)-(\d*)", request)
            if not match:
                return self.reply(416)
            start, end = int(match[1]), min(end, int(match[2] or end))
            if start > end:
                return self.reply(416)
            fields["Content-Range"] = "bytes %d-%d/%d" % (start, end, size)
        mime = {".m3u8": "application/vnd.apple.mpegurl", ".ts": "video/mp2t", ".mkv": "video/x-matroska"}.get(file.suffix, "video/mp4")
        with file.open("rb") as source:
            source.seek(start)
            self.reply(206 if request else 200, source.read(end - start + 1), mime, fields)


def verify(root, server, run):
    base = "http://%s:%s" % server.server_address

    def get(path, status, headers=None, method="GET"):
        conn = http.client.HTTPConnection(*server.server_address, timeout=10)
        conn.request(method, path, headers=headers or {})
        response = conn.getresponse()
        data = response.read()
        conn.close()
        if response.status != status:
            raise ValueError((path, response.status))
        return response.headers, data

    fields = {"Referer": base + "/entry", "Range": "bytes=300-1199"}
    get("/access.mp4", 403)
    redirect, _ = get("/access.mp4", 302, fields)
    get(redirect["Location"], 403, fields)
    fields["Cookie"] = redirect["Set-Cookie"].split(";")[0]
    response, content = get(redirect["Location"], 206, fields)
    assert content == (root / "demo.mp4").read_bytes()[300:1200]
    assert response["Content-Range"].startswith("bytes 300-1199/")
    assert get("/demo.mp4", 200, method="HEAD")[1] == b""
    assert get("/stream", 200)[1].decode("utf-8-sig").strip().startswith("#EXTM3U")
    assert len(json.loads(get("/api", 200)[1])["list"]) == 8
    print("HTTP Referer, 302, path cookie, 206 byte comparison, HEAD, BOM, API passed", flush=True)
    for path in ["demo.mp4", base + "/demo.mp4", base + "/master.m3u8", base + "/fragmented.m3u8", "dual.mkv", "ten.mp4", "uhd.mp4"]:
        run("-xerror -i " + path + " -map 0:v -map 0:a -f null -")
        print("Decoded video and audio to null:", path, flush=True)
    run("-xerror -ss 8 -i " + base + "/demo.mp4 -t 2 -map 0:v -map 0:a -f null -")
    print("Network MP4 seek decoded", flush=True)

    # Revisit earlier offsets after a forward seek. Check the upstream fixture
    # independently of the actual iOS proxy, covered by MediaProxyTests.
    comparisons = 0
    for name in ["demo.mp4", "child0.ts", "fragmented0.m4s", "uhd.mp4"]:
        file = root / name
        size = file.stat().st_size
        with file.open("rb") as original:
            for start, stop in [(0, 2), (size - 16381, size), (32761, 98309),
                                (size // 2, min(size, size // 2 + 131079)), (511, 65571)]:
                assert 0 <= start < stop <= size
                span = "%d-%d" % (start, stop - 1)
                header, body = get("/" + name + "?variant=1", 206, {"Range": "bytes=" + span})
                assert header["Content-Range"] == "bytes %s/%d" % (span, size)
                assert int(header["Content-Length"]) == stop - start
                original.seek(start)
                assert body == original.read(stop - start)
                comparisons += 1
        get("/" + name, 416, {"Range": "bytes=%d-" % size})
    print("Loopback Range byte comparisons:", comparisons, "and four out-of-bounds checks passed", flush=True)

    def fingerprints(path, at, label):
        dest = root / (label + ".framemd5")
        run("-xerror -ss %d -i %s -t 1 -map 0:v:0 -map 0:a:0 -f framemd5 -y %s" % (at, path, dest.name))
        samples = {0: [], 1: []}
        for line in dest.read_text(encoding="ascii").splitlines():
            if not line or line.startswith("#"):
                continue
            parts = line.split(",")
            samples[int(parts[0])].append(parts[-1].strip())
        assert len(samples[0]) >= 20 and len(samples[1]) >= 30
        return samples

    for name in ["demo.mp4", "master.m3u8", "fragmented.m3u8"]:
        for at in (1, 12, 4):
            # The master uses a query string, valid over HTTP but not part of
            # the local filename. The sole rendition is child.m3u8.
            reference = "child.m3u8" if name == "master.m3u8" else name
            local = fingerprints(reference, at, "local")
            remote = fingerprints(base + "/" + name, at, "remote")
            assert local == remote, (name, at, "decoded frame mismatch")
        print("Local and loopback audio/video frame hashes match after seeks to 1s, 12s, 4s:", name, flush=True)


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--ffmpeg", default="ffmpeg")
    parser.add_argument("--serve", action="store_true")
    parser.add_argument("--bind", default="127.0.0.1")
    args = parser.parse_args()
    with tempfile.TemporaryDirectory(prefix="cattv-matrix-") as folder:
        root = pathlib.Path(folder)

        def run(command):
            subprocess.run([args.ffmpeg, "-hide_banner", "-loglevel", "error", "-nostdin"] + command.split(),
                           cwd=root, timeout=120, check=True)
        generate(root, run)
        with http.server.ThreadingHTTPServer((args.bind, 0), functools.partial(Service, root=root)) as server:
            threading.Thread(target=server.serve_forever, daemon=True).start()
            try:
                verify(root, server, run)
                if args.serve:
                    print("http://%s:%s/config" % server.server_address, flush=True)
                    threading.Event().wait()
            finally:
                server.shutdown()


if __name__ == "__main__":
    main()
