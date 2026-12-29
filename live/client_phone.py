# -*- coding: utf-8 -*-
"""الطرف اللي على الموبايل — نسخة اختبار بلا واجهة، وفيها نفس اللي هيبقى في التطبيق:

- الميكروفون بيتبعت فريمات ٢٠ مللي بإيقاع مطلق (مش sleep بعد الشغل).
- الجيتر بافر ١٥٠ مللي، drop-oldest فوق ٢٤٠، والـunderrun بيتحسب.
- إعادة التوصيل جزء من التصميم: قارئ لكل اتصال، ولو السوكيت اتقفل بنفتح واحد
  جديد على طول ونبعت آخر رقم تسلسلي، والسيرفر يبعت اللي فاتنا.
"""
import asyncio
import collections
import json
import os
import random
import sys
import time
import wave

import websockets

FRAME = 320            # ١٦٠ عينة × ٢ بايت = ٢٠ مللي على ٨ كيلو
BUF_TARGET = 0.150
BUF_MAX = 0.240


def frame(kind, seq, payload=b""):
    return bytes([kind]) + int(seq).to_bytes(4, "little") + payload


def parse(data):
    return data[0], int.from_bytes(data[1:5], "little"), data[5:]


def read_wav(path):
    with wave.open(path, "rb") as w:
        return w.getframerate(), w.readframes(w.getnframes())


def write_wav(path, rate, pcm):
    with wave.open(path, "wb") as w:
        w.setnchannels(1)
        w.setsampwidth(2)
        w.setframerate(rate)
        w.writeframes(pcm)


class Link:
    def __init__(self, url, role, room="default"):
        self.url, self.role, self.room = url, role, room
        self.ws = None
        self.last_seq = 0
        self.reconnects = 0
        self.hold = False

    async def connect(self):
        ws = await websockets.connect(self.url, ping_interval=None, max_size=1 << 20)
        await ws.send(json.dumps({"role": self.role, "room": self.room,
                                  "resume_from": self.last_seq}))
        self.ws = ws
        return ws

    def drop(self):
        ws, self.ws = self.ws, None
        if ws is not None:
            asyncio.ensure_future(ws.close())


async def run(url, mic_path, out_path, seconds=8.0, drop_at=0.0, jitter=0.0):
    rate, mic = read_wav(mic_path)
    link = Link(url, "phone")
    await link.connect()
    out = bytearray()
    buf = collections.deque()
    stats = {"sent": 0, "recv": 0, "dropped": 0, "underruns": 0, "max_buf": 0}
    t0 = time.monotonic()
    stop = {"v": False}

    async def sender():
        i = 0
        next_at = time.monotonic()
        while time.monotonic() - t0 < seconds and i * FRAME < len(mic):
            ws = link.ws
            if ws is not None:
                try:
                    await ws.send(frame(1, stats["sent"], mic[i * FRAME:(i + 1) * FRAME]))
                    stats["sent"] += 1
                except Exception:
                    link.drop()
            i += 1
            next_at += 0.020
            delay = next_at - time.monotonic()
            await asyncio.sleep(delay if delay > 0 else 0)

    def push(payload):
        stats["recv"] += 1
        buf.append(payload)
        if len(buf) * 0.020 > BUF_MAX:
            drop = len(buf) - int(BUF_TARGET / 0.020)
            for _ in range(drop):
                buf.popleft()
            stats["dropped"] += drop
        stats["max_buf"] = max(stats["max_buf"], len(buf))

    async def deliver(payload, delay):
        await asyncio.sleep(delay)
        push(payload)

    async def read_one(ws):
        try:
            async for data in ws:
                if isinstance(data, str):
                    # رسالة تحكم نصية (hello) — مش فريم صوت
                    try:
                        msg = json.loads(data)
                    except Exception:
                        msg = {}
                    if msg.get("t") == "hello":
                        print("PHONE | hello | replayed=%s at %.1fs last_seq=%d"
                              % (msg.get("replayed"), time.monotonic() - t0, link.last_seq),
                              flush=True)
                    continue
                kind, seq, payload = parse(data)
                if kind == 3:
                    try:
                        msg = json.loads(payload.decode())
                    except Exception:
                        msg = {}
                    if msg.get("t") == "hello":
                        print("PHONE | hello | replayed=%s at %.1fs last_seq=%d"
                              % (msg.get("replayed"), time.monotonic() - t0, link.last_seq),
                              flush=True)
                    continue
                if kind != 2:
                    continue
                link.last_seq = max(link.last_seq, seq)
                # الجيتر بيتحاكى من غير ما يوقف القراية: كل فريم بيتسلّم بعد
                # تأخير عشوائي في تاسك لوحده — زي الشبكة الحقيقية بالظبط.
                if jitter > 0:
                    asyncio.ensure_future(deliver(payload, random.random() * jitter))
                else:
                    push(payload)

        except Exception:
            pass
        finally:
            if link.ws is ws:
                link.drop()

    async def reader():
        seen = None
        while not stop["v"]:
            ws = link.ws
            if ws is not None and ws is not seen:
                seen = ws
                asyncio.ensure_future(read_one(ws))
            await asyncio.sleep(0.05)

    async def supervisor():
        while not stop["v"]:
            if link.ws is None and not link.hold:
                try:
                    await link.connect()
                    link.reconnects += 1
                except Exception:
                    await asyncio.sleep(0.2)
            await asyncio.sleep(0.1)

    async def player():
        deadline = time.monotonic() + 1.0
        while len(buf) < int(BUF_TARGET / 0.020) and time.monotonic() < deadline:
            await asyncio.sleep(0.010)
        next_at = time.monotonic()
        while time.monotonic() - t0 < seconds:
            if buf:
                out.extend(buf.popleft())
            else:
                stats["underruns"] += 1
                out.extend(b"\x00" * FRAME)
            next_at += 0.020
            delay = next_at - time.monotonic()
            await asyncio.sleep(delay if delay > 0 else 0)

    async def killer():
        if drop_at <= 0:
            return
        await asyncio.sleep(drop_at)
        link.hold = True
        link.drop()
        print("PHONE | link-drop | simulated 1s outage", flush=True)
        await asyncio.sleep(1.0)
        link.hold = False
        print("PHONE | link-back | outage over, reconnecting", flush=True)

    try:
        await asyncio.wait_for(
            asyncio.gather(sender(), reader(), supervisor(), player(), killer()),
            timeout=seconds + 2.0)
    except asyncio.TimeoutError:
        pass
    stop["v"] = True
    link.drop()
    write_wav(out_path, rate, bytes(out))
    print("PHONE | live-metrics | frames_up=%d frames_down=%d dropped=%d "
          "underruns=%d buffer_max_ms=%d reconnects=%d bytes_out=%d"
          % (stats["sent"], stats["recv"], stats["dropped"], stats["underruns"],
             int(stats["max_buf"] * 20), link.reconnects, len(out)), flush=True)


if __name__ == "__main__":
    url, mic, out = sys.argv[1], sys.argv[2], sys.argv[3]
    secs = float(sys.argv[4]) if len(sys.argv) > 4 else 8.0
    jit = float(os.environ.get("JITTER", "0.300"))
    drop = float(os.environ.get("DROP_AT", "3.0"))
    asyncio.run(run(url, mic, out, secs, drop, jit))
