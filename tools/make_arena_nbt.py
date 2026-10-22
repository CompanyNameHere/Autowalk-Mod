#!/usr/bin/env python3
"""Writes the empty GameTest arena structure (air only). Re-run if arena size must change."""
import gzip, struct, sys

SIZES = [(24, 10, 24), (160, 12, 64), (80, 14, 40), (1100, 16, 64)]  # keep in sync with Scenarios / Marathon
DATA_VERSION = 3955  # 1.21.1

def s(v):
    b = v.encode()
    return struct.pack(">H", len(b)) + b

def tag(tid, name, payload):
    return bytes([tid]) + s(name) + payload


def make(W, H, D, path):
    out = b""
    out += tag(3, "DataVersion", struct.pack(">i", DATA_VERSION))
    out += tag(9, "size", bytes([3]) + struct.pack(">i", 3) + struct.pack(">iii", W, H, D))
    entry = tag(8, "Name", s("minecraft:air")) + b"\x00"
    out += tag(9, "palette", bytes([10]) + struct.pack(">i", 1) + entry)
    out += tag(9, "blocks", bytes([10]) + struct.pack(">i", 0))
    out += tag(9, "entities", bytes([10]) + struct.pack(">i", 0))
    root = bytes([10]) + s("") + out + b"\x00"
    with gzip.open(path, "wb") as f:
        f.write(root)
    print("wrote", path)

base = sys.argv[1] if len(sys.argv) > 1 else "src/gametest/resources/data/autowalk/structure"
for (W, H, D) in SIZES:
    name = "arena" if (W, H, D) == (24, 10, 24) else f"arena_{W}x{H}x{D}"
    make(W, H, D, f"{base}/{name}.nbt")
