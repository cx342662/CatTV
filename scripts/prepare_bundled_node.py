"""Prepare the fixed signed ARM64 component for a bundled CatTV build."""
import gzip
import hashlib
import json
from pathlib import Path
import sys

# Same package as the optional runtime. NodePackageTest checks the signature of
# this exact manifest with the app's pinned public key before publishing.
PACKAGE_SHA256 = "bacd2f2df71bbee01e7b1bdddd5d4691961605443223ec61253b2a916e38274a"
ROOT = Path(__file__).resolve().parents[1]


def prepare(package, destination):
    if hashlib.sha256(package.read_bytes()).hexdigest() != PACKAGE_SHA256:
        raise ValueError("Unexpected component digest")
    signed = json.loads((ROOT / "app/src/test/resources/node-v1.json").read_bytes())
    with package.open("rb") as stream:
        if json.loads(stream.readline(8192)) != signed:
            raise ValueError("Unexpected signed manifest")
        payload = stream.read()
    if len(payload) != signed["size"] or hashlib.sha256(payload).hexdigest() != signed["sha256"]:
        raise ValueError("Unexpected compressed library")
    lib = gzip.decompress(payload)
    if (len(lib) != signed["elfSize"] or hashlib.sha256(lib).hexdigest() != signed["elfSha256"]
            or signed["abi"] != "arm64-v8a" or signed["jni"] != 1
            or lib[:6] != b"\x7fELF\x02\x01" or int.from_bytes(lib[18:20], "little") != 183):
        raise ValueError("Unexpected ARM64 library")
    destination.parent.mkdir(parents=True, exist_ok=True)
    destination.write_bytes(lib)


if __name__ == "__main__":
    prepare(Path(sys.argv[1]), Path(sys.argv[2]))
