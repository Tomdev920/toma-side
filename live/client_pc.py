# -*- coding: utf-8 -*-
"""الطرف اللي على الكمبيوتر — نسخة اختبار بلا واجهة.

بيبعت wav (الميكروفون) فريمات ٢٠ مللي، وبيستقبل اللي جاي من الموبايل ويكتبه
في wav تاني. وبيبعت ping كل ثانية عشان نقيس زمن الرحلة.
"""
import asyncio
import json
import sys
import time
import wave

import websockets

FRAME = 320  # 160 عينة × 2 بايت = ٢٠ مللي على ٨ كيلو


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


async def run(url, up_path, out_path, seconds=10.0):
    rate, up = read_wav(up_path)
    got = bytearray()
    sent = 0
    recv = 0
    rtts = []
    pings = {}
    t0 = time.monotonic()

    async with websockets.connect(url, ping_interval=None, max_size=1 << 20) as ws:
        await ws.send(json.dumps({"role": "pc", "room": "default"}))

        async def sender():
            nonlocal sent
            i = 0
            next_at = time.monotonic()
            while time.monotonic() - t0 < seconds and i * FRAME < len(up):
                await ws.send(frame(2, sent, up[i * FRAME:(i + 1) * FRAME]))
                sent += 1
                i += 1
                await asyncio.sleep(0.020)

        async def receiver():
            nonlocal recv
            async for data in ws:
                if isinstance(data, str):
                    try:
                        msg = json.loads(data)
                    except Exception:
                        msg = {}
                    if msg.get("t") == "hello":
                        print("pc hello: %s" % msg, flush=True)
                    continue
                kind, seq, payload = parse(data)
                if kind == 1:
                    got.extend(payload)
                    recv += 1
                elif kind == 3:
                    try:
                        msg = json.loads(payload.decode())
                    except Exception:
                        continue
                    if msg.get("t") == "pong":
                        sent_at = pings.pop(msg.get("id"), None)
                        if sent_at:
                            rtts.append((time.monotonic() - sent_at) * 1000)
                    elif msg.get("t") == "hello":
                        print("pc hello: %s" % msg, flush=True)

        async def pinger():
            i = 0
            while time.monotonic() - t0 < seconds:
                pings[i] = time.monotonic()
                await ws.send(frame(3, i, json.dumps({"t": "ping", "id": i}).encode()))
                i += 1
                await asyncio.sleep(1.0)

        try:
            await asyncio.wait_for(asyncio.gather(sender(), receiver(), pinger()),
                                   timeout=seconds + 1.0)
        except asyncio.TimeoutError:
            pass

    write_wav(out_path, rate, bytes(got))
    rtt = sum(rtts) / len(rtts) if rtts else -1
    print("PC | live-metrics | frames_up=%d frames_down=%d bytes_down=%d "
          "rtt_ms=%.0f" % (sent, recv, len(got), rtt), flush=True)


if __name__ == "__main__":
    url, up, out = sys.argv[1], sys.argv[2], sys.argv[3]
    secs = float(sys.argv[4]) if len(sys.argv) > 4 else 10.0
    asyncio.run(run(url, up, out, secs))
