#!/usr/bin/env python3
"""
Bad-network simulator for local end-to-end tests (no root, no tc needed).

Sits between the app and a local MediaMTX and degrades the link:
  udp  LISTEN TARGET   for SRT
  tcp  LISTEN TARGET   for RTSP / RTMP (RTSPS / RTMPS work too, it never looks inside)

Conditions come from a JSON file that is re-read every 200 ms, so a test can change them mid-stream:
  {"loss": 5, "delay_ms": 150, "jitter_ms": 50, "kbps": 1500, "down": false}
  loss      % of UDP datagrams dropped (each direction)
  delay_ms  one-way delay added to every packet / chunk (+ random jitter up to jitter_ms)
  kbps      bandwidth cap per direction (0 = none). UDP behaves like a real bottleneck: up to
            queue_ms (default 250) of backlog is queued, anything beyond is dropped
  down      true = link dead: everything is silently dropped (TCP: data is held, as on a dead cell link)
  reset     true = TCP: close every open connection once and refuse new ones while set

Prints one line per second: bytes forwarded, drops, open connections.
"""
import asyncio, json, os, random, sys, time

mode, listen, target, cfg_path = sys.argv[1], int(sys.argv[2]), int(sys.argv[3]), sys.argv[4]
cfg = {}
stats = {"up": 0, "down": 0, "drop": 0, "conns": 0}


async def watch_cfg():
    global cfg
    mtime = None
    while True:
        try:
            m = os.path.getmtime(cfg_path)
            if m != mtime:
                mtime = m
                with open(cfg_path) as f:
                    cfg = json.load(f)
                print(time.strftime("%H:%M:%S"), "conditions", cfg, flush=True)
        except (OSError, ValueError):
            pass
        await asyncio.sleep(0.2)


def delay():
    return (cfg.get("delay_ms", 0) + random.uniform(0, cfg.get("jitter_ms", 0))) / 1000


class Pacer:
    """Token bucket for the bandwidth cap of one direction."""
    def __init__(self):
        self.t = time.monotonic()

    def backlog(self):
        return max(0.0, self.t - time.monotonic())

    async def take(self, n):
        kbps = cfg.get("kbps", 0)
        if not kbps:
            self.t = time.monotonic(); return
        self.t = max(self.t, time.monotonic() - 0.2) + n * 8 / (kbps * 1000)
        wait = self.t - time.monotonic()
        if wait > 0:
            await asyncio.sleep(wait)


async def report():
    while True:
        await asyncio.sleep(1)
        print(time.strftime("%H:%M:%S"), f"up={stats['up']//1024}KiB down={stats['down']//1024}KiB drop={stats['drop']} conns={stats['conns']}", flush=True)


# ---------------- UDP (SRT) ----------------
class Udp(asyncio.DatagramProtocol):
    def __init__(self, loop):
        self.loop, self.client, self.upstream = loop, None, None
        self.pace = {"up": Pacer(), "down": Pacer()}
        self.last_due = {"up": 0.0, "down": 0.0}

    def connection_made(self, transport):
        self.transport = transport

    def datagram_received(self, data, addr):
        self.client = addr
        self.forward(data, "up")

    def forward(self, data, direction):
        if cfg.get("down") or random.uniform(0, 100) < cfg.get("loss", 0):
            stats["drop"] += 1; return
        if cfg.get("kbps") and self.pace[direction].backlog() > cfg.get("queue_ms", 250) / 1000:
            stats["drop"] += 1; return    # bottleneck queue full
        stats[direction] += len(data)
        self.loop.create_task(self.send(data, direction))

    async def send(self, data, direction):
        await self.pace[direction].take(len(data))
        # Jitter without reordering: real links delay packets unevenly but keep them in order
        # (random per-packet delays reorder them, which SRT then reports as heavy loss).
        due = max(time.monotonic() + delay(), self.last_due[direction])
        self.last_due[direction] = due
        wait = due - time.monotonic()
        if wait > 0: await asyncio.sleep(wait)
        if direction == "up": self.upstream.sendto(data)
        elif self.client: self.transport.sendto(data, self.client)


class UdpUpstream(asyncio.DatagramProtocol):
    def __init__(self, front):
        self.front = front

    def datagram_received(self, data, addr):
        self.front.forward(data, "down")


# ---------------- TCP (RTSP / RTMP) ----------------
open_conns = set()


async def pipe(reader, writer, direction):
    pace = Pacer()
    q = asyncio.Queue()

    async def sender():
        while True:
            due, data = await q.get()
            if data is None: break
            wait = due - time.monotonic()
            if wait > 0: await asyncio.sleep(wait)
            while cfg.get("down"):          # dead link: hold the bytes, as a stalled cell link does
                await asyncio.sleep(0.05)
            writer.write(data)
            await writer.drain()
    task = asyncio.create_task(sender())
    try:
        while True:
            data = await reader.read(16384)
            if not data: break
            await pace.take(len(data))
            stats[direction] += len(data)
            await q.put((time.monotonic() + delay(), data))
    except (ConnectionError, OSError):
        pass
    finally:
        await q.put((0, None))
        try: await task
        except (ConnectionError, OSError): pass
        writer.close()


async def handle(cr, cw):
    if cfg.get("reset"):
        cw.close(); return
    try:
        ur, uw = await asyncio.open_connection("127.0.0.1", target)
    except OSError:
        cw.close(); return
    stats["conns"] += 1
    pair = (cw, uw); open_conns.add(pair)
    try:
        await asyncio.gather(pipe(cr, uw, "up"), pipe(ur, cw, "down"))
    finally:
        open_conns.discard(pair); stats["conns"] -= 1


async def resetter():
    was = False
    while True:
        now = bool(cfg.get("reset"))
        if now and not was:
            for cw, uw in list(open_conns):
                for w in (cw, uw):
                    try: w.transport.abort()
                    except Exception: pass
        was = now
        await asyncio.sleep(0.1)


async def main():
    loop = asyncio.get_running_loop()
    asyncio.create_task(watch_cfg()); asyncio.create_task(report())
    if mode == "udp":
        front = Udp(loop)
        await loop.create_datagram_endpoint(lambda: front, local_addr=("127.0.0.1", listen))
        up, _ = await loop.create_datagram_endpoint(lambda: UdpUpstream(front), remote_addr=("127.0.0.1", target))
        front.upstream = up
        await asyncio.Event().wait()
    else:
        asyncio.create_task(resetter())
        server = await asyncio.start_server(handle, "127.0.0.1", listen)
        async with server: await server.serve_forever()

asyncio.run(main())
