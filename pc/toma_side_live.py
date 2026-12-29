# -*- coding: utf-8 -*-
"""المكالمة الحية — الطرف اللي على الكمبيوتر.

تومة بيبقى دماغ بس: السماعة والمايك بتوع الكمبيوتر بيتقفلوا، والموبايل هو
الودن والبق. الموديول ده بيفتح السوكيت، بيسلّم صوت الموبايل لدالة انت بتوصلها
(مدخل تومة)، وبياخد صوت تومة من دالة تانية ويبعته للموبايل.

مفيش منطق صوت هنا: ترميز وتوقيت وبافر بس. اللي بيسمع وبيتكلم هو اللي بره.

    live = LiveCall(on_phone_audio=..., next_agent_audio=...)
    live.start()          # بيفتح السوكيت وبيعلن إن الصوت المحلي لازم يتقفل
    live.stop()           # بيقفل ويرجّع الصوت المحلي
"""
import io
import json
import os
import threading
import time
import wave

import websockets.sync.client as ws_sync

FRAME = 320           # ٢٠ مللي على ٨ كيلو مونو ١٦ بت
RATE = 8000
TARGET_MS = 150
MAX_MS = 240
DEFAULT_URL = "wss://toma-live.tom-salawat.workers.dev/ws"


def log(kind, detail=u"", extra=u""):
    try:
        import toma_shared
        toma_shared.log_line("LIVE", detail or kind, extra)
    except Exception:
        try:
            print(u"LIVE | %s | %s" % (kind, detail))
        except Exception:
            pass


def frame(kind, seq, payload=b""):
    return bytes([kind]) + int(seq).to_bytes(4, "little") + payload


def parse(data):
    if len(data) < 5:
        return None, 0, b""
    return data[0], int.from_bytes(data[1:5], "little"), data[5:]


class LiveCall:
    """مكالمة حية واحدة. start() بتفتح، stop() بتقفل وبتلخّص الأرقام."""

    def __init__(self, on_phone_audio=None, next_agent_audio=None,
                 url=None, on_detach=None, on_attach=None):
        self.url = url or DEFAULT_URL
        self.on_phone_audio = on_phone_audio
        self.next_agent_audio = next_agent_audio
        self.on_detach = on_detach
        self.on_attach = on_attach
        self._ws = None
        self._alive = threading.Event()
        self._buf = []
        self._buf_lock = threading.Lock()
        self._seq = 0
        self.frames_up = 0
        self.frames_down = 0
        self.dropped = 0
        self.underruns = 0
        self.max_depth = 0
        self.peer = False
        self.error = u""

    # ------------------------------------------------------------ الحياة
    def start(self):
        self._alive.set()
        self._ws = ws_sync.connect(self.url, open_timeout=15, close_timeout=5, max_size=None)
        self._ws.send(json.dumps({"role": "pc", "room": "default", "resume_from": 0}))
        log("start", self.url)
        if self.on_detach:
            try:
                self.on_detach()
            except Exception as exc:
                log("detach-failed", str(exc)[:120])
        threading.Thread(target=self._reader, daemon=True, name="toma-live-rx").start()
        threading.Thread(target=self._player, daemon=True, name="toma-live-play").start()
        threading.Thread(target=self._sender, daemon=True, name="toma-live-tx").start()
        return self

    def stop(self):
        self._alive.clear()
        try:
            self._ws.close()
        except Exception:
            pass
        if self.on_attach:
            try:
                self.on_attach()
            except Exception as exc:
                log("attach-failed", str(exc)[:120])
        log("metrics", u"frames_up=%d frames_down=%d dropped=%d underruns=%d "
                       u"buffer_max_ms=%d peer=%s err=%s"
            % (self.frames_up, self.frames_down, self.dropped, self.underruns,
               self.max_depth * 20, self.peer, self.error[:60]))

    # ------------------------------------------------------------ الخيوط
    def _reader(self):
        try:
            while self._alive.is_set():
                data = self._ws.recv()
                if isinstance(data, str):
                    try:
                        msg = json.loads(data)
                    except Exception:
                        continue
                    if msg.get("t") == "hello":
                        self.peer = bool(msg.get("peer"))
                        log("hello", u"peer=%s replayed=%s" % (self.peer, msg.get("replayed")))
                    continue
                kind, seq, payload = parse(data)
                if kind != 1:      # ١ = صوت جاي من الموبايل
                    continue
                self.frames_down += 1
                with self._buf_lock:
                    self._buf.append(payload)
                    cap = MAX_MS // 20
                    while len(self._buf) > cap:
                        self._buf.pop(0)
                        self.dropped += 1
                    self.max_depth = max(self.max_depth, len(self._buf))
        except Exception as exc:
            if self._alive.is_set():
                self.error = str(exc)[:120]
                log("reader-failed", self.error)

    def _player(self):
        """بياخد من البافر كل ٢٠ مللي ويسلّمه لمدخل تومة."""
        target = TARGET_MS // 20
        deadline = time.monotonic() + 1.0
        while self._alive.is_set():
            with self._buf_lock:
                depth = len(self._buf)
            if depth >= target or time.monotonic() > deadline:
                break
            time.sleep(0.01)
        next_at = time.monotonic()
        while self._alive.is_set():
            with self._buf_lock:
                payload = self._buf.pop(0) if self._buf else None
            if payload is None:
                self.underruns += 1
                payload = b"\x00" * FRAME
            if self.on_phone_audio:
                try:
                    self.on_phone_audio(payload)
                except Exception as exc:
                    self.error = "phone_audio: %s" % str(exc)[:80]
            next_at += 0.020
            delay = next_at - time.monotonic()
            if delay > 0:
                time.sleep(delay)

    def _sender(self):
        """بياخد صوت تومة فريم فريم ويبعته — الإيقاع مطلق مش sleep بعد الشغل."""
        next_at = time.monotonic()
        while self._alive.is_set():
            payload = None
            if self.next_agent_audio:
                try:
                    payload = self.next_agent_audio()
                except Exception as exc:
                    self.error = "agent_audio: %s" % str(exc)[:80]
            if payload:
                try:
                    self._ws.send(frame(2, self._seq, payload))   # ٢ = صوت رايح للموبايل
                    self._seq += 1
                    self.frames_up += 1
                except Exception as exc:
                    self.error = str(exc)[:120]
                    break
            next_at += 0.020
            delay = next_at - time.monotonic()
            if delay > 0:
                time.sleep(delay)


# ------------------------------------------------------------------ اختبار بلا واجهة
def _wav_frames(path):
    with wave.open(path, "rb") as w:
        pcm = w.readframes(w.getnframes())
    return [pcm[i:i + FRAME] for i in range(0, len(pcm), FRAME)]


def _selftest(url, uplink, downlink, seconds=8.0):
    """تومة مزيّف: بيبعت ملف مكان صوته، وبيستقبل في ملف مكان سماعته."""
    up = _wav_frames(uplink)
    idx = {"i": 0}
    got = io.BytesIO()

    def next_agent_audio():
        if idx["i"] >= len(up):
            return None
        payload = up[idx["i"]]
        idx["i"] += 1
        return payload

    def on_phone_audio(payload):
        got.write(payload)

    live = LiveCall(on_phone_audio=on_phone_audio, next_agent_audio=next_agent_audio, url=url)
    live.start()
    time.sleep(seconds)
    live.stop()
    data = got.getvalue()
    with wave.open(downlink, "wb") as w:
        w.setnchannels(1)
        w.setsampwidth(2)
        w.setframerate(RATE)
        w.writeframes(data)
    print(u"PC | live-metrics | frames_up=%d frames_down=%d dropped=%d underruns=%d "
          u"buffer_max_ms=%d peer=%s bytes_down=%d"
          % (live.frames_up, live.frames_down, live.dropped, live.underruns,
             live.max_depth * 20, live.peer, len(data)))
    return live


if __name__ == "__main__":
    import sys
    url = sys.argv[1] if len(sys.argv) > 1 else DEFAULT_URL
    uplink = sys.argv[2] if len(sys.argv) > 2 else "tone.wav"
    downlink = sys.argv[3] if len(sys.argv) > 3 else "live-down.wav"
    secs = float(sys.argv[4]) if len(sys.argv) > 4 else 8.0
    _selftest(url, uplink, downlink, secs)
