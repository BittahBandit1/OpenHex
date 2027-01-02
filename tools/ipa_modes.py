#!/usr/bin/env python3
"""ipa_modes.py FILE.ipa... : make every file in an IPA readable by everyone (0644, folders and the program 0755), in place.
Files copied from an external drive can be readable by their owner only, and on iOS an app runs as another user than the one
that installs it. Only the zip's directory is changed: the contents stay as they are."""
import struct, sys

def fix(path):
    with open(path, "r+b") as f:
        f.seek(0, 2); size = f.tell(); back = min(size, 1 << 17); f.seek(size - back); tail = f.read()
        e = tail.rfind(b"PK\5\6"); assert e >= 0, "no zip directory"
        count, clen, cofs = struct.unpack("<HII", tail[e + 10:e + 20])
        if cofs == 0xFFFFFFFF or clen == 0xFFFFFFFF or count == 0xFFFF:    # zip64
            l = tail.rfind(b"PK\6\7", 0, e); z = struct.unpack("<Q", tail[l + 8:l + 16])[0]
            f.seek(z); r = f.read(56); assert r[:4] == b"PK\6\6"
            count, clen, cofs = struct.unpack("<QQQ", r[32:56])
        f.seek(cofs); d = bytearray(f.read(clen)); p = n = 0
        for _ in range(count):
            assert d[p:p + 4] == b"PK\1\2"
            nl, xl, cl = struct.unpack("<HHH", d[p + 28:p + 34]); name = d[p + 46:p + 46 + nl].decode()
            attr, = struct.unpack("<I", d[p + 38:p + 42]); old = attr >> 16
            new = 0o040755 if name.endswith("/") else 0o100755 if name.endswith(".app/OpenHex") else 0o100644
            if old != new: n += 1; d[p + 38:p + 42] = struct.pack("<I", new << 16 | (attr & 0xFFFF))
            p += 46 + nl + xl + cl
        assert p == clen
        f.seek(cofs); f.write(d)
    print(f"{path}: {n} of {count} entries' permissions set")

for a in sys.argv[1:]: fix(a)
