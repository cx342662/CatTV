"""List FFmpeg codecs and filters registered in the audited ARM Android APKs.

Read the ELF relocation tables directly. No Android code is executed.
Re-check the two FFmpeg iterators after any native dependency change.
"""

import argparse
import hashlib
import struct
import zipfile
from collections import defaultdict


# FFmpeg iterator array VA, entry count and SHA-256 prefix for these specific builds.
# See docs/advanced-video-194.md for the verification procedure.
TABLES = {
    "arm64-v8a": {
        "libavcodec.so": (0xb4e890, 520, "7b8f01f83a5f8b36"),
        "libffmpegJNI.so": (0x14b750, 11, "358545f4c9aa9e2e"),
        "libavfilter.so": (0x235b8, 4, "83287b42435002ab"),
    },
    "armeabi-v7a": {
        "libavcodec.so": (0xae2c84, 520, "22a6c469ed6b1bf7"),
        "libffmpegJNI.so": (0x139d08, 11, "96cad106422545e3"),
        "libavfilter.so": (0x1f6a4, 4, "ef1df82d1700729d"),
    },
}


def read_registry(raw, start, count, filters):
    arm64 = raw[4] == 2
    stride = 8 if arm64 else 4
    header = struct.unpack_from("<16sHHIQQQIHHHHHH" if arm64 else "<16sHHIIIIIHHHHHH", raw)
    sections = [struct.unpack_from("<IIQQQQIIQQ" if arm64 else "<IIIIIIIIII", raw,
                                   header[6] + index * header[-3]) for index in range(header[-2])]

    def offset(address):
        for section in sections:
            if section[2] & 2 and section[3] <= address < section[3] + section[5]:
                return address - section[3] + section[4]
        raise ValueError(f"Unmapped virtual address {address:#x}")

    pointers = {}
    for section in sections:
        if section[1] not in (4, 9):  # SHT_RELA (ARM64) or SHT_REL (ARM32)
            continue
        data = raw[section[4]:section[4] + section[5]]
        if arm64:
            for address, info, value in struct.iter_unpack("<QQq", data):
                if info == 1027:  # R_AARCH64_RELATIVE
                    pointers[address] = value
        else:
            symbols = sections[section[6]][4]
            for address, info in struct.iter_unpack("<II", data):
                if info == 23:  # R_ARM_RELATIVE
                    pointers[address] = struct.unpack_from("<I", raw, offset(address))[0]
                elif info & 255 == 2:  # R_ARM_ABS32 references exported decoders in libffmpegJNI
                    value = struct.unpack_from("<I", raw, symbols + (info >> 8) * 16 + 4)[0]
                    pointers[address] = value + struct.unpack_from("<I", raw, offset(address))[0]

    groups = defaultdict(list)
    for i in range(count):
        entry = pointers[start + i * stride]
        name = offset(pointers[entry])
        kind = "filters"
        if not filters:
            media_type = struct.unpack_from("<i", raw, offset(entry) + 2 * stride)[0]
            kind = {0: "video", 1: "audio", 3: "subtitle"}[media_type]
        groups[kind].append(raw[name:raw.index(b"\0", name)].decode("ascii"))
    return groups


def inspect(path):
    with zipfile.ZipFile(path) as apk:
        found = False
        for abi, libraries in TABLES.items():
            prefix = f"lib/{abi}/"
            if not any(name.startswith(prefix) for name in apk.namelist()):
                continue
            found = True
            for name, (start, count, signature) in libraries.items():
                raw = apk.read(prefix + name)
                digest = hashlib.sha256(raw).hexdigest()
                if abi == "arm64-v8a" and name == "libavfilter.so" and digest.startswith("66ca5343a84bf294"):
                    start, count, signature = 0x51438, 11, "66ca5343a84bf294"
                if not digest.startswith(signature):
                    raise ValueError(f"Recheck iterator addresses for updated {abi}/{name}")
                groups = read_registry(raw, start, count, name == "libavfilter.so")
                for kind, entries in groups.items():
                    print(abi, name, kind, len(entries), *entries)
        if not found:
            raise ValueError("The APK contains no audited ARM ABI")


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("apk", nargs="+")
    for apk in parser.parse_args().apk:
        inspect(apk)
