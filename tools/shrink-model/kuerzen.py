"""Schneidet den Wortschatz eines Vosk-Modells auf eine Wortliste zurueck. Akustik (am, ivector) bleibt unveraendert.
Aufruf: kuerzen.py <modell> <ziel> <anzahl haeufiger woerter>"""
import struct, sys, os, shutil, json, time
import numpy as np
src, dst, count = sys.argv[1], sys.argv[2], int(sys.argv[3])
def rd(f, fmt): return struct.unpack("<" + fmt, f.read(struct.calcsize("<" + fmt)))
def rs(f): return f.read(rd(f, "i")[0])
def ws(b): return struct.pack("<i", len(b)) + b
def header(f):
    magic, = rd(f, "i"); assert magic == 2125659606
    return [rs(f), rs(f), *rd(f, "iiQqqq")]          # typ, kante, version, flags, eigenschaften, start, zustaende, kanten
def put(h): return struct.pack("<i", 2125659606) + ws(h[0]) + ws(h[1]) + struct.pack("<iiQqqq", *h[2:])
def symbols(f):
    magic, = rd(f, "i"); assert magic == 2125658996
    name = rs(f); avail, n = rd(f, "qq"); out = {}
    for _ in range(n): w = rs(f); out[w.decode("utf-8")] = rd(f, "q")[0]
    return name, avail, out
# ---- Woerter waehlen
with open(f"{src}/graph/Gr.fst", "rb") as f: gh = header(f); name, avail, words = symbols(f)
import wordfreq
extra = set(json.load(open(os.path.join(os.path.dirname(os.path.abspath(__file__)), "pflicht.json"), encoding="utf-8")))
def near(a, b, limit):                                # aehnlich geschriebene Woerter als Verwechslungsschutz
    if abs(len(a) - len(b)) > limit: return False
    row = list(range(len(b) + 1))
    for i, x in enumerate(a, 1):
        new = [i]
        for j, y in enumerate(b, 1): new.append(min(row[j] + 1, new[-1] + 1, row[j - 1] + (x != y)))
        row = new
    return row[-1] <= limit
same = {"klaudia"}                                    # klingt genauso
alike = {w for w in words if near(w, "claudia", 2) or near(w, "klaudia", 2)} - same
freq = [w for w in wordfreq.top_n_list("de", 40 * count) if w in words and w not in same][:count]
keep = ({"claudia", "hey", "[unk]"} | extra | alike | set(freq)) & set(words)
special = {w: i for w, i in words.items() if w.startswith("<") or w.startswith("#") or w in ("!SIL", "[unk]")}
chosen = {w: words[w] for w in keep} | special
print(f"Woerter: {len(words)} -> {len(chosen)} (klangaehnlich {len(alike)}), besondere: {sorted(special)[:12]}")
# ---- Netz lesen
t0 = time.time()
with open(f"{src}/graph/HCLr.fst", "rb") as f:
    outer = header(f); magic, = rd(f, "i"); assert magic == 446681434, magic
    ih = header(f); print("Netz innen:", ih)
    assert ih[0] == b"const" and not ih[3] & 3
    aligned = bool(ih[3] & 4) or ih[2] == 1
    def align():
        if aligned: f.seek((f.tell() + 15) // 16 * 16)
    align(); S = np.frombuffer(f.read(ih[6] * 20), dtype=[("w", "<f4"), ("pos", "<u4"), ("n", "<u4"), ("ni", "<u4"), ("no", "<u4")]).copy()
    align(); A = np.frombuffer(f.read(ih[7] * 16), dtype=[("i", "<i4"), ("o", "<i4"), ("w", "<f4"), ("to", "<i4")]).copy()
    assert (S["pos"][1:] == S["pos"][:-1] + S["n"][:-1]).all() and S["pos"][-1] + S["n"][-1] == len(A)
    have = rd(f, "?")[0]; assert have
    tail = f.read()
print(f"{len(S)} Zustaende, {len(A)} Kanten, Zusatzdaten {len(tail)/1e6:.1f} MB")
# ---- Zusatzdaten: je Zustand die von dort erreichbaren Woerter
p = 0
def take(fmt):
    global p; r = struct.unpack_from("<" + fmt, tail, p); p += struct.calcsize("<" + fmt); return r
first, = take("?")
assert not first, "Eingabeseite nicht erwartet"
second, = take("?"); assert second
reach_input, keep_relabel = take("??"); start_map = p
if keep_relabel:
    n, = take("q"); p += 8 * n
final_label, nsets = take("iq"); sets_from = p
buf = np.frombuffer(tail, np.uint8); offs = np.empty(nsets + 1, np.int64)
for k in range(nsets):
    offs[k] = p; m = struct.unpack_from("<q", tail, p)[0]; p += 8 + 8 * m + 4
offs[nsets] = p
print("Zusatz: Eingabe", reach_input, "Umnummerierung", keep_relabel, "Endmarke", final_label, "Mengen", nsets, "Rest", len(tail) - p)
assert p == len(tail) and nsets == len(S)
# ---- Kanten mit fremden Woertern weg, dann alles, was nicht mehr auf einem Weg vom Anfang zum Ende liegt
ok = np.zeros(max(A["o"].max(), max(words.values())) + 2, bool); ok[0] = True; ok[list(chosen.values())] = True
foreign = A["o"].max() > max(words.values()); print("Kantenwoerter ausserhalb der Liste:", foreign)
src_of = np.repeat(np.arange(len(S)), S["n"]); live = ok[A["o"]]
from collections import deque
def reachable(starts, a, b):
    order = np.argsort(a, kind="stable"); b = b[order]; idx = np.searchsorted(a[order], np.arange(len(S) + 1))
    seen = np.zeros(len(S), bool); seen[starts] = True; front = np.asarray(starts)
    while len(front):
        parts = [b[idx[x]:idx[x + 1]] for x in front]; nxt = np.unique(np.concatenate(parts)) if parts else front[:0]
        front = nxt[~seen[nxt]]; seen[front] = True
    return seen
fwd = reachable([ih[5]], src_of[live], A["to"][live]); bwd = reachable(np.flatnonzero(np.isfinite(S["w"])), A["to"][live], src_of[live])
good = fwd & bwd; live &= good[src_of] & good[A["to"]]; new = np.cumsum(good) - 1
assert good[ih[5]]
A2 = A[live].copy(); A2["to"] = new[A2["to"]]; s2 = src_of[live]; ns = int(good.sum()); S2 = np.zeros(ns, S.dtype); S2["w"] = S["w"][good]
def per(mask): return np.bincount(new[s2[mask]], minlength=ns)
S2["n"] = per(np.ones(len(A2), bool)); S2["ni"] = per(A2["i"] == 0); S2["no"] = per(A2["o"] == 0); S2["pos"] = np.concatenate([[0], np.cumsum(S2["n"])[:-1]])
# ---- schreiben
if os.path.exists(dst): shutil.rmtree(dst)
shutil.copytree(src, dst, ignore=shutil.ignore_patterns("HCLr.fst", "Gr.fst"))
ih2 = list(ih); ih2[5], ih2[6], ih2[7] = int(new[ih[5]]), ns, len(A2)
with open(f"{dst}/graph/HCLr.fst", "wb") as f:
    f.write(put(outer) + struct.pack("<i", 446681434) + put(ih2))
    def pad():
        if aligned: f.write(b"\0" * (-f.tell() % 16))
    pad(); f.write(S2.tobytes()); pad(); f.write(A2.tobytes()); f.write(b"\1" + tail[:sets_from - 8] + struct.pack("<q", ns))
    lens = np.diff(offs)[good]; begin = offs[:-1][good]
    f.write(b"".join(tail[x:x + l] for x, l in zip(begin, lens)))
sym = struct.pack("<i", 2125658996) + ws(name) + struct.pack("<qq", max(chosen.values()) + 1, len(chosen)) + b"".join(ws(w.encode()) + struct.pack("<q", i) for w, i in sorted(chosen.items(), key=lambda x: x[1]))
import math                                           # Sprachwissen in Kurzform: nur, wie haeufig jedes Wort ist
bonus = float(sys.argv[4]) if len(sys.argv) > 4 else 0.0
cost = {w: -math.log(max(wordfreq.word_frequency(w, "de"), 1e-7)) for w in keep if w not in special}
cost["claudia"] = max(cost["claudia"] - bonus, 0.5); cost["[unk]"] = 9.0
arcs = sorted((words[w], c) for w, c in cost.items())
print("Kosten: claudia %.1f, hey %.1f, glaub %.1f, dir %.1f, die %.1f" % tuple(cost[w] for w in ("claudia", "hey", "glaub", "dir", "die")))
with open(f"{dst}/graph/Gr.fst", "wb") as f:
    f.write(put([b"vector", b"standard", 2, 3, 3, 0, 1, len(arcs)]) + sym + sym + struct.pack("<fq", 0.0, len(arcs)))
    f.write(b"".join(struct.pack("<iifi", i, i, c, 0) for i, c in arcs))
size = lambda d: sum(os.path.getsize(os.path.join(r, x)) for r, _, fs in os.walk(d) for x in fs) / 1e6
print(f"{ns} Zustaende, {len(A2)} Kanten; Netz {os.path.getsize(dst + '/graph/HCLr.fst')/1e6:.2f} MB; Modell {size(src):.1f} -> {size(dst):.1f} MB; {time.time()-t0:.0f} s")