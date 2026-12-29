# -*- coding: utf-8 -*-
"""ريلاي المكالمة الحية — WebSocket، صوت في الاتجاهين.

الغرفة واحدة (room) فيها طرفين: pc و phone. السيرفر مابيفهمش الصوت، بيوصّل
الفريمات زي ما هي، وبيحتفظ بآخر ~٢ ثانية من كل اتجاه عشان الطرف اللي اتقطع
يكمّل من غير ما يضيع كلام.

شكل الفريم: 1 بايت نوع + 4 بايت رقم متسلسل (LE) + الصوت.
  1 = صوت من الموبايل للكمبيوتر
  2 = صوت من الكمبيوتر للموبايل
  3 = تحكم (JSON) — ping/pong/hello/metrics
"""
import asyncio
import collections
import json
import sys
import time

import websockets

ROOMS = {}
BACKLOG = 100          # ٢ ثانية عند ٢٠ مللي للفريم


class Room:
    def __init__(self):
        self.clients = {}
        self.backlog = {1: collections.deque(maxlen=BACKLOG), 2: collections.deque(maxlen=BACKLOG)}
        self.counts = {1: 0, 2: 0}

    def peer(self, role):
        for r, ws in self.clients.items():
            if r != role and ws is not None:
                return ws
        return None


def frame(kind, seq, payload=b""):
    return bytes([kind]) + int(seq).to_bytes(4, "little") + payload


def parse(data):
    if len(data) < 5:
        return None, 0, b""
    return data[0], int.from_bytes(data[1:5], "little"), data[5:]


async def handler(ws):
    role = None
    room = None
    room_id = "default"
    try:
        hello = json.loads(await asyncio.wait_for(ws.recv(), timeout=10))
        role = hello.get("role")
        room_id = hello.get("room") or "default"
        room = ROOMS.setdefault(room_id, Room())
        room.clients[role] = ws
        resume = int(hello.get("resume_from") or 0)
        # اللي فاته وقت القطع بيتبعت له على طول
        back = room.backlog[2 if role == "phone" else 1]
        replayed = 0
        for fr in back:
            kind, seq, _ = parse(fr)
            if seq > resume:
                await ws.send(fr)
                replayed += 1
        await ws.send(frame(3, 0, json.dumps({"t": "hello", "role": role,
                                              "peer": room.peer(role) is not None,
                                              "replayed": replayed}).encode()))
        async for data in ws:
            if isinstance(data, str):
                continue
            kind, seq, _ = parse(data)
            if kind in (1, 2):
                room.backlog[kind].append(data)
                room.counts[kind] += 1
                peer = room.peer(role)
                if peer is not None:
                    try:
                        await peer.send(data)
                    except Exception:
                        pass
            elif kind == 3:
                peer = room.peer(role)
                if peer is not None:
                    try:
                        await peer.send(data)
                    except Exception:
                        pass
    except Exception as exc:
        sys.stderr.write("ws error: %s\n" % (str(exc)[:120],))
    finally:
        if room is not None and role in room.clients and room.clients[role] is ws:
            room.clients[role] = None


async def main(port=8765):
    async with websockets.serve(handler, "0.0.0.0", port, max_size=1 << 20):
        print("live relay on %d" % port, flush=True)
        await asyncio.Future()


if __name__ == "__main__":
    port = int(sys.argv[1]) if len(sys.argv) > 1 else 8765
    try:
        asyncio.run(main(port))
    except KeyboardInterrupt:
        pass
