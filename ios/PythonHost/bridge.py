"""CatTV's local, synchronous Spider adapter for CPython on WebAssembly."""
import base64
import inspect
import json
import sys
import types
import urllib.request
from io import BytesIO
from urllib.error import HTTPError
from email.message import Message
from urllib.response import addinfourl
from urllib.parse import urlencode
from js import prompt

class TransportError(Exception):
    pass

class Response:
    def __init__(self, reply, url):
        self.url = url
        self.content = base64.b64decode(reply["body"], validate=True)
        self.encoding = "utf-8"
        self.status_code = self.status = reply["status"]
        self.headers = {"Content-Type": reply.get("mime", "")}
        self.ok = 200 <= self.status < 300

    @property
    def text(self):
        return self.content.decode(self.encoding, errors="replace")

    def json(self):
        return json.loads(self.content)

    def raise_for_status(self):
        if not self.ok:
            raise TransportError()

    def read(self):
        return self.content

    def __enter__(self):
        return self

    def __exit__(self, *args):
        pass

class Session:
    def __init__(self):
        self.headers = {}

    def request(self, method, url, *, params=None, data=None, headers=None, **options):
        if params:
            url += ("&" if "?" in url else "?") + urlencode(params, doseq=True)
        h = {**self.headers, **(headers or {})}
        if options.get("json") is not None:
            data = json.dumps(options["json"], ensure_ascii=False)
            h.setdefault("Content-Type", "application/json")
        elif isinstance(data, dict):
            data = urlencode(data, doseq=True)
            h.setdefault("Content-Type", "application/x-www-form-urlencoded")
        if isinstance(data, str):
            data = data.encode()
        body = base64.b64encode(data or b"").decode()
        msg = json.dumps({"method": method.upper(), "url": url, "headers": h, "body": body})
        reply = json.loads(prompt("cat-http", msg) or "{}")
        if "status" not in reply:
            raise TransportError()
        return Response(reply, url)

    def get(self, url, params=None, **options):
        return self.request("GET", url, params=params, **options)

    def post(self, url, data=None, **options):
        return self.request("POST", url, data=data, **options)

class Spider:
    def fetch(self, url, **options):
        return requests.get(url, **options)

    def post(self, url, **options):
        return requests.post(url, **options)

    def log(self, *args):
        pass

base = sys.modules["base"] = types.ModuleType("base")
base.spider = sys.modules["base.spider"] = types.ModuleType("base.spider")
base.spider.Spider = Spider
requests = sys.modules["requests"] = types.ModuleType("requests")
requests.Session = requests.session = Session
requests.get, requests.post = Session().get, Session().post

# Keep standard urllib reads on the same native, user-approved transport.
# No native file or cookie store is exposed to the interpreter.
def local_urlopen(url, data=None, timeout=None, *, context=None):
    req = url if isinstance(url, urllib.request.Request) else urllib.request.Request(url, data=data)
    if data is not None:
        req.data = data
    response = Session().request(req.get_method(), req.full_url, data=req.data, headers=dict(req.header_items()))
    headers = Message()
    headers["Content-Type"] = response.headers["Content-Type"]
    stream = BytesIO(response.content)
    if not response.ok:
        raise HTTPError(req.full_url, response.status, "HTTP error", headers, stream)
    return addinfourl(stream, headers, req.full_url, response.status)

urllib.request.urlopen = local_urlopen

def call_compatible(method, *variants):
    sig = inspect.signature(method)
    for args in variants:
        try:
            sig.bind(*args)
        except TypeError:
            continue
        return method(*args)
    raise TypeError()

_instance = None

def _cat_invoke(payload):
    global _instance
    try:
        arg = json.loads(payload)
        op = arg["method"]
        p = arg.get("parameters", {})
        if op == "load":
            _instance = None
            module = sys.modules["cat_site"] = types.ModuleType("cat_site")
            module.__file__ = "site.py"
            exec(compile(arg["source"], "site.py", "exec"), module.__dict__)
            cls = module.Spider
            if cls is Spider or not callable(getattr(cls, "homeContent", None)):
                raise TypeError()
            candidate = cls()
            if callable(getattr(candidate, "init", None)):
                call_compatible(candidate.init, ("",), ())
            _instance = candidate
            result = {}
        else:
            s = _instance
            page = p.get("pg", "1")
            if op == "homeContent":
                result = call_compatible(s.homeContent, (True,), ())
            elif op == "homeVideoContent":
                result = getattr(s, "homeVideoContent", lambda: {"list":[]})()
            elif op == "categoryContent":
                filters = json.loads(base64.b64decode(p.get("ext") or "e30="))
                result = s.categoryContent(p["t"], page, True, filters)
            elif op == "detailContent":
                result = s.detailContent([p["ids"]])
            elif op == "searchContent":
                result = call_compatible(s.searchContent, (p["wd"], False, page), (p["wd"], False), (p["wd"],))
            elif op == "playerContent":
                result = call_compatible(s.playerContent, (p.get("flag", ""), p["play"], []),
                                         (p.get("flag", ""), p["play"]))
            else:
                raise ValueError()
        if isinstance(result, (str, bytes)):
            result = json.loads(result)
        if not isinstance(result, dict):
            raise TypeError()
        return json.dumps({"value":result}, ensure_ascii=False, allow_nan=False)
    except ModuleNotFoundError as exc:
        name = (exc.name or "").split(".")[0]
        return json.dumps({"error":"dependency", "module": name if name.isidentifier() and len(name) <= 40 else ""})
    except TransportError:
        return '{"error":"network"}'
    except SyntaxError as exc:
        return json.dumps({"error":"syntax", "line": exc.lineno or 0})
    except BaseException:
        return '{"error":"script"}'
