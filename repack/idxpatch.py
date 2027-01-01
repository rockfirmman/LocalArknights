#!/usr/bin/env python3
"""Parse / rebuild Arknights .idx (FlatBuffers) and inject legacy gacha pools."""
import struct, json, sys, re, time

def parse_idx(d):
    b = d[0x80:]
    u32 = lambda o: struct.unpack_from('<I', b, o)[0]
    s32 = lambda o: struct.unpack_from('<i', b, o)[0]
    u16 = lambda o: struct.unpack_from('<H', b, o)[0]
    def ti(t):
        so = s32(t); vt = t - so
        vlen = u16(vt); tlen = u16(vt + 2); nf = (vlen - 4) // 2
        return vlen, tlen, [u16(vt + 4 + 2 * i) for i in range(nf)], t
    def gstr(p):
        s = p + u32(p); l = u32(s)
        return b[s + 4:s + 4 + l]
    root = u32(0); _, _, rf, _ = ti(root)
    p1 = root + rf[1]; v1 = p1 + u32(p1); n1 = u32(v1)
    p2 = root + rf[2]; v2 = p2 + u32(p2); n2 = u32(v2)
    bundles = []
    for i in range(n1):
        e = v1 + 4 + 4 * i; t = e + u32(e); vlen, tlen, ff, _ = ti(t)
        name = gstr(t + ff[0])
        f1 = u32(t + ff[1]) if len(ff) > 1 and ff[1] else None
        f2 = u32(t + ff[2]) if len(ff) > 2 and ff[2] else None
        deps = []
        if len(ff) > 3 and ff[3]:
            q = t + ff[3]; tg = q + u32(q); n = u32(tg)
            deps = list(struct.unpack_from('<%dI' % n, b, tg + 4))
        kind = (vlen, tlen, tuple(ff))
        bundles.append([name, f1, f2, deps, kind])
    assets = []
    for i in range(n2):
        e = v2 + 4 + 4 * i; t = e + u32(e); vlen, tlen, ff, _ = ti(t)
        f0 = gstr(t + ff[0])
        f1 = u32(t + ff[1]) if len(ff) > 1 and ff[1] else None
        f2 = gstr(t + ff[2]) if len(ff) > 2 and ff[2] else None
        f3 = gstr(t + ff[3]) if len(ff) > 3 and ff[3] else None
        kind = (vlen, tlen, tuple(ff))
        assets.append([f0, f1, f2, f3, kind])
    return b[0:0], bundles, assets

# kinds
BK_A = (12, 20, (12, 8, 4, 16))   # name, f1, f2, deps
BK_B = (12, 16, (8, 0, 4, 12))    # name, -, f2, deps
BK_C = (12, 12, (4, 0, 0, 8))     # name, -, -, deps
AK_D = (12, 20, (16, 4, 12, 8))   # key, bundle idx, asset name, path
AK_E = (8, 12, (8, 4))            # key, bundle idx
ROOT_KIND = (10, 12, (0, 4, 8))

class FB:
    def __init__(self, header):
        self.buf = bytearray(header)
        self.vt = {}
    def a4(self):
        while len(self.buf) % 4: self.buf.append(0)
    def u32(self, v):
        self.a4(); p = len(self.buf); self.buf += struct.pack('<I', v & 0xffffffff); return p
    def patch(self, p, v):
        struct.pack_into('<I', self.buf, p, v & 0xffffffff)
    def vtable(self, kind):
        if kind in self.vt: return self.vt[kind]
        vlen, tlen, offs = kind
        self.a4(); p = len(self.buf)
        self.buf += struct.pack('<HH', vlen, tlen)
        for o in offs: self.buf += struct.pack('<H', o)
        self.vt[kind] = p
        return p
    def string(self, data):
        if isinstance(data, str): data = data.encode('utf8')
        self.a4(); p = len(self.buf)
        self.buf += struct.pack('<I', len(data)) + data + b'\x00'
        while len(self.buf) % 4: self.buf.append(0)
        return p
    def u32vec(self, vals):
        self.a4(); p = len(self.buf)
        self.buf += struct.pack('<I', len(vals))
        for v in vals: self.buf += struct.pack('<I', v)
        return p
    def str_uoff(self, field_pos, s):
        tp = self.string(s); self.patch(field_pos, tp - field_pos)
    def vec_uoff(self, field_pos, vals):
        tp = self.u32vec(vals); self.patch(field_pos, tp - field_pos)

def build_idx(header, bundles, assets):
    fb = FB(header)
    # root
    fb.a4(); root_uoff_pos = len(fb.buf); fb.buf += b'\x00\x00\x00\x00'
    vtr = fb.vtable(ROOT_KIND)
    fb.a4(); root_pos = len(fb.buf)
    fb.buf += struct.pack('<I', root_pos - vtr) + b'\x00' * 8
    fb.patch(root_uoff_pos, root_pos - root_uoff_pos)
    # vectors
    fb.a4(); bvec = len(fb.buf); fb.buf += struct.pack('<I', len(bundles)) + b'\x00' * (4 * len(bundles))
    fb.a4(); avec = len(fb.buf); fb.buf += struct.pack('<I', len(assets)) + b'\x00' * (4 * len(assets))
    fb.patch(root_pos + 4, bvec - (root_pos + 4))
    fb.patch(root_pos + 8, avec - (root_pos + 8))
    # vtables for kinds
    for k in (BK_A, BK_B, BK_C, AK_D, AK_E): fb.vtable(k)
    # bundles
    bvec_entries = bvec + 4
    for i, (name, f1, f2, deps, kind) in enumerate(bundles):
        vlen, tlen, offs = kind; vt = fb.vtable(kind)
        fb.a4(); tp = len(fb.buf)
        fb.buf += struct.pack('<I', tp - vt) + b'\x00' * (tlen - 4)
        off0 = offs[0]; fb.str_uoff(tp + off0, name)
        if len(offs) > 1 and offs[1]:
            fb.patch(tp + offs[1], f1 or 0)
        if len(offs) > 2 and offs[2]:
            fb.patch(tp + offs[2], f2 or 0)
        if len(offs) > 3 and offs[3]:
            fb.vec_uoff(tp + offs[3], deps)
        fb.patch(bvec_entries + 4 * i, tp - (bvec_entries + 4 * i))
    # assets
    avec_entries = avec + 4
    for i, (f0, f1, f2, f3, kind) in enumerate(assets):
        vlen, tlen, offs = kind; vt = fb.vtable(kind)
        fb.a4(); tp = len(fb.buf)
        fb.buf += struct.pack('<I', tp - vt) + b'\x00' * (tlen - 4)
        fb.str_uoff(tp + offs[0], f0 or b'')
        if len(offs) > 1 and offs[1]:
            fb.patch(tp + offs[1], f1 or 0)
        if len(offs) > 2 and offs[2]:
            fb.str_uoff(tp + offs[2], f2 if f2 is not None else b'')
        if len(offs) > 3 and offs[3]:
            fb.str_uoff(tp + offs[3], f3 if f3 is not None else b'')
        fb.patch(avec_entries + 4 * i, tp - (avec_entries + 4 * i))
    return bytes(fb.buf)

if __name__ == '__main__':
    src = sys.argv[1]
    d = open(src, 'rb').read()
    header = d[:0x80]
    _, bundles, assets = parse_idx(d)
    print('parsed bundles', len(bundles), 'assets', len(assets))
    out = build_idx(header, bundles, assets)
    print('rebuilt size', len(out), 'orig', len(d))
    open(sys.argv[2], 'wb').write(out)
