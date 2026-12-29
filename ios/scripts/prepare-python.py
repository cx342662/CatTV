"""Build a self-contained WebKit runtime. Never download code at app startup."""
import base64
import hashlib
import json
from pathlib import Path
import tarfile
import time
import zipfile
from urllib.request import urlopen

ROOT = Path(__file__).resolve().parent.parent
OUT = ROOT / "build/PythonRuntime"
CACHE = ROOT / "build/archives"
LICENSE = ROOT / "build/PlayerLicenses"
HOST = ROOT / "PythonHost"

def resource(path, url, expected):
    if path.is_file() and hashlib.sha256(path.read_bytes()).hexdigest() == expected:
        return path
    for attempt in range(3):
        try:
            with urlopen(url, timeout=60) as response:
                data = response.read(10 * 1024 * 1024)
            if hashlib.sha256(data).hexdigest() == expected:
                path.write_bytes(data)
                return path
        except OSError:
            if attempt == 2:
                raise
        if attempt < 2:
            time.sleep(2 ** attempt)
    raise ValueError("Runtime verification failed for " + path.name)

def prepare():
    for folder in (CACHE, OUT, LICENSE):
        folder.mkdir(parents=True, exist_ok=True)
    package = resource(CACHE / "pyodide-0.27.7.tgz",
                       "https://registry.npmjs.org/pyodide/-/pyodide-0.27.7.tgz",
                       "89d5d952675eb08e11286e52c7238f1248ce71726e896db9703e73bef23dc343")
    resource(LICENSE / "Pyodide.txt", "https://raw.githubusercontent.com/pyodide/pyodide/0.27.7/LICENSE",
             "1f256ecad192880510e84ad60474eab7589218784b9a50bc7ceee34c2b91f1d5")
    resource(LICENSE / "CPython.txt", "https://raw.githubusercontent.com/python/cpython/v3.12.7/LICENSE",
             "3b2f81fe21d181c499c59a256c8e1968455d6689d269aa85373bfb6af41da3bf")
    resource(LICENSE / "Python-OpenSSL.txt", "https://raw.githubusercontent.com/openssl/openssl/OpenSSL_1_1_1w/LICENSE",
             "c32913b33252e71190af2066f08115c69bc9fddadf3bf29296e20c835389841c")
    with tarfile.open(package) as archive:
        def get(name):
            return archive.extractfile("package/" + name).read()
        for name in ("pyodide.js", "pyodide.asm.js"):
            (OUT / name).write_bytes(get(name))
        blobs = {name: base64.b64encode(get(name)).decode("ascii") for name in
                 ("pyodide.asm.wasm", "python_stdlib.zip", "pyodide-lock.json")}
        blobs["bridge.py"] = base64.b64encode((HOST / "bridge.py").read_bytes()).decode("ascii")
        lock = json.loads(get("pyodide-lock.json"))["packages"]
        notices = []

        def include(package_name):
            meta = lock[package_name]
            filename = meta["file_name"]
            if filename in blobs:
                return
            link = "https://cdn.jsdelivr.net/pyodide/v0.27.7/full/" + filename
            path = resource(CACHE / filename, link, meta["sha256"])
            blobs[filename] = base64.b64encode(path.read_bytes()).decode("ascii")
            with zipfile.ZipFile(path) as wheel:
                for entry in wheel.namelist():
                    if Path(entry).name.lower().startswith(("license", "copyright", "copying")):
                        notices.append(filename + "\n" + wheel.read(entry).decode("utf-8", errors="replace"))
            for dependency in meta["depends"]:
                include(dependency)

        for name in ("ssl", "beautifulsoup4", "lxml", "pycryptodome", "cryptography"):
            include(name)
        (LICENSE / "PythonModules.txt").write_text("\n\n".join(notices), encoding="utf-8")
        (OUT / "assets.js").write_text("const catAssets=" + json.dumps(blobs) + ";\n", encoding="ascii")
    for name in ("index.html", "runtime.js"):
        (OUT / name).write_bytes((HOST / name).read_bytes())

if __name__ == "__main__":
    prepare()
