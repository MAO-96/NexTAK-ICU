#!/usr/bin/env python3
"""
What a viewer on the server actually got during an e2e run.

  analyze.py stream-core/build/e2e/<name>

Reads <name>.t0 (test start + phases), <name>.segments.tsv and <name>.N.ts from reader.sh, and
<name>.status.tsv from the test. Prints per phase: seconds with video, longest gap, frame rate,
and how long after each outage ended the picture came back.
"""
import json, subprocess, sys
from collections import Counter

base = sys.argv[1]
lines = open(base + ".t0").read().strip().split("\n")
t0 = float(lines[0])
phases = [(int(l.split("\t")[0]), json.loads(l.split("\t", 1)[1])) for l in lines[1:]]
bounds, t = [], 0
for sec, cond in phases:
    bounds.append((t, t + sec, cond)); t += sec
total = t

segs = [l.split("\t") for l in open(base + ".segments.tsv").read().strip().split("\n")[1:]]
video_times = []          # seconds since t0 at which a video frame reached the reader
bad_pts = 0
for n, start in segs:
    out = subprocess.run(["ffprobe", "-v", "error", "-select_streams", "v:0", "-show_entries", "packet=pts_time",
                          "-of", "csv=p=0", f"{base}.{n}.ts"], capture_output=True, text=True).stdout.split()
    pts = [float(x.strip(",")) for x in out if x.strip(",") not in ("N/A", "")]
    if not pts: continue
    p0 = pts[0]
    for a, b in zip(pts, pts[1:]):
        if b <= a: bad_pts += 1
    # the reader starts when the path appears; frames are then read in real time
    video_times += [float(start) - t0 + (p - p0) for p in pts]

bins = Counter(int(x) for x in video_times if 0 <= x < total)
print(f"{base.split('/')[-1]}: {len(segs)} reader segment(s) (= publisher sessions seen by the server), non-increasing pts: {bad_pts}")
for i, (a, b, cond) in enumerate(bounds):
    secs = range(int(a), int(b))
    have = [s for s in secs if bins.get(s, 0) >= 5]
    gap, longest = 0, 0
    for s in secs:
        gap = 0 if bins.get(s, 0) >= 5 else gap + 1
        longest = max(longest, gap)
    fps = sum(bins.get(s, 0) for s in have) / max(1, len(have))
    line = f"  phase {i} {a:>4}-{b:<4}s {json.dumps(cond):<55} video {len(have):>3}/{len(secs):<3}s  longest gap {longest:>2}s  {fps:4.1f} fps"
    if i > 0 and bounds[i - 1][2].get("down") and not cond.get("down"):
        back = next((s - int(a) for s in secs if bins.get(s, 0) >= 5), None)
        line += f"  back after {back}s" if back is not None else "  NOT back"
    print(line)

status = [l.split("\t") for l in open(base + ".status.tsv").read().strip().split("\n")[1:]]
states = Counter(r[1] for r in status)
print("  app status seconds:", dict(states))
