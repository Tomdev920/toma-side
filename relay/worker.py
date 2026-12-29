# -*- coding: utf-8 -*-
"""ريلاي تومة الجانبي — Cloudflare Worker (Python).

قناة واحدة بين تومة على الكمبيوتر وتطبيق تومة على الموبايل، من غير أي طرف تالت
في النص: مفيش SIP، مفيش RTP، مفيش لينفون. الكمبيوتر بيرفع الجملة كملف صوت كامل،
والموبايل بينزّله كامل قبل ما يشغّله — يعني مفيش باكت يتضيّع في النص.

ليه بولينج ومش WebSocket: الاتصال اللي بيفضل مفتوح بيقطع على شبكة الموبايل،
وإعادة توصيله بتأخّر الرنة. طلب HTTPS كل ثانيتين-تلاتة بسيط، بيعدّي من ورا أي
NAT، ومابيتعلّقش على حاجة عشان تنام. الرنة بتوصل في نفس الثانية تقريبًا.

التخزين:
  D1  — فهرس المكالمات وحالتها (قراءة متسقة، مفيش تأخير انتشار).
  KV  — ملف الصوت نفسه (بيتكتب مرة وبيتقرا مرة، والتطبيق بيعيد المحاولة لو لسه).

المسارات (كلها تحت /api/v1):
  GET  /health                      من غير مفتاح — للتشخيص من التطبيق
  POST /calls                       مكالمة جديدة: {text, voice, dur, size, sha256}
  PUT  /calls/<id>/audio            جسم الطلب = بايتات wav
  GET  /calls?since=<ms>            المكالمات الجاهزة بعد وقت معيّن
  GET  /calls/<id>/audio            بايتات wav
  POST /calls/<id>/state            {state, note} — answered / declined / played / failed
  GET  /calls/<id>/state            آخر حالة (الكمبيوتر بيسأل بيها)

الشكل ده هو نفسه اللي في pc/toma_side_send.py وفي تطبيق الأندرويد — أي تغيير
لازم يتحط في التلاتة مع بعض.
"""

import base64
import hmac
import json
import time

from workers import Response, WorkerEntrypoint

NAME = "toma-side-relay"
VERSION = "1.0.0"
API = "/api/v1"
CALL_TTL_SECONDS = 86400          # يوم واحد وبعدها المكالمة بتتشال
MAX_AUDIO_BYTES = 8 * 1024 * 1024  # سقف ملف الصوت (سنة كلام مش دقيقة)

SCHEMA = [
    """CREATE TABLE IF NOT EXISTS calls (
         id TEXT PRIMARY KEY,
         ts INTEGER NOT NULL,
         text TEXT,
         voice TEXT,
         dur REAL,
         size INTEGER,
         sha256 TEXT,
         caller TEXT,
         target TEXT,
         mode TEXT,
         ready INTEGER NOT NULL DEFAULT 0,
         state TEXT NOT NULL DEFAULT 'new',
         state_ts INTEGER
       )""",
    "CREATE INDEX IF NOT EXISTS idx_calls_ts ON calls (ts)",
    "ALTER TABLE calls ADD COLUMN caller TEXT",
    "ALTER TABLE calls ADD COLUMN target TEXT",
    "ALTER TABLE calls ADD COLUMN mode TEXT",
    "ALTER TABLE calls ADD COLUMN brief TEXT",
    "ALTER TABLE calls ADD COLUMN transcript TEXT",
    """CREATE TABLE IF NOT EXISTS events (
         id TEXT NOT NULL,
         ts INTEGER NOT NULL,
         state TEXT,
         note TEXT
       )""",
]


def _json(payload, status=200):
    return Response(json.dumps(payload, ensure_ascii=False),
                    status=status,
                    headers={"content-type": "application/json; charset=utf-8"})


def _err(message, status=400, code=""):
    return _json({"ok": False, "error": message, "code": code}, status)


def _now_ms():
    return int(time.time() * 1000)



def _py(obj):
    """قيم الـJS بترجع JsProxy — بنحوّلها لبايثون عادي قبل أي شغل عليها."""
    try:
        return obj.to_py()
    except Exception:
        return obj


def _row(obj):
    """صف واحد من D1 كقاموس بايثون، أو {} لو مفيش."""
    val = _py(obj)
    if val is None:
        return {}
    if isinstance(val, dict):
        return val
    try:
        return dict(val)
    except Exception:
        return {}


def _rows(obj):
    """نتيجة D1 كقايمة قواميس."""
    val = _py(obj)
    if isinstance(val, dict):
        items = val.get("results") or []
    else:
        items = getattr(val, "results", None) or []
    out = []
    for item in _py(items) or []:
        out.append(_row(item))
    return out


def _bytes(obj):
    """ArrayBuffer من KV → bytes."""
    if obj is None:
        return b""
    for attempt in (lambda: bytes(_py(obj)), lambda: bytes(memoryview(_py(obj))),
                    lambda: bytes(obj)):
        try:
            return attempt()
        except Exception:
            continue
    return b""


def _same(a, b):
    try:
        return hmac.compare_digest(str(a or ""), str(b or ""))
    except Exception:
        return False


class Default(WorkerEntrypoint):
    # ------------------------------------------------------------ المساعدات
    async def _db(self):
        """الجداول بتتعمل مرة واحدة، وبتتأكد كل مرة من غير أي كتابة زيادة."""
        db = self.env.DB
        for stmt in SCHEMA:
            try:
                await db.prepare(stmt).run()
            except Exception:
                pass
        return db

    def _authed(self, request):
        key = request.headers.get("x-toma-key") or ""
        if not key:
            auth = request.headers.get("authorization") or ""
            if auth.lower().startswith("bearer "):
                key = auth[7:]
        return _same(key, self.env.TOMA_KEY)

    async def _state(self, db, call_id, state, note=""):
        await db.prepare(
            "INSERT INTO events (id, ts, state, note) VALUES (?, ?, ?, ?)"
        ).bind(call_id, _now_ms(), state, note).run()
        await db.prepare(
            "UPDATE calls SET state = ?, state_ts = ? WHERE id = ?"
        ).bind(state, _now_ms(), call_id).run()

    # ------------------------------------------------------------ الـfetch
    async def fetch(self, request):
        url = request.url
        path = url.split("://", 1)[-1]
        slash = path.find("/")
        path = path[slash:] if slash >= 0 else "/"
        if "?" in path:
            path, query = path.split("?", 1)
        else:
            query = ""
        method = request.method.upper()

        if path in ("/", "/index.html"):
            return Response(_LANDING, headers={"content-type": "text/html; charset=utf-8"})

        if path == API + "/health":
            return _json({"ok": True, "name": NAME, "version": VERSION, "now": _now_ms()})

        if not path.startswith(API):
            return _err("not found", 404)

        if not self._authed(request):
            return _err("مفتاح غلط", 401, "auth")

        rest = path[len(API):]

        try:
            db = await self._db()

            # ---------------------------------------- نص المكالمة بعد ما تقفل
            if rest.startswith("/calls/") and rest.endswith("/transcript") and method == "POST":
                cid = rest[len("/calls/"):-len("/transcript")]
                body = await request.json()
                if not isinstance(body, dict):
                    return _err("جسم الطلب لازم يكون JSON")
                turns = body.get("turns") or []
                if not isinstance(turns, list):
                    return _err("turns لازم تكون لستة", 400, "turns")
                payload = json.dumps(
                    {"turns": turns[:400], "ended": str(body.get("ended") or "")[:40]},
                    ensure_ascii=False,
                )
                await db.prepare("UPDATE calls SET transcript = ? WHERE id = ?").bind(payload, cid).run()
                return _json({"ok": True, "call_id": cid, "turns": len(turns[:400])})

            # ------------------------------------------------ مكالمة جديدة
            if rest == "/calls" and method == "POST":
                body = await request.json()
                if not isinstance(body, dict):
                    return _err("جسم الطلب لازم يكون JSON")
                text = str(body.get("text") or "")[:2000]
                caller = str(body.get("caller") or "تومة")[:40]
                target = str(body.get("target") or "")[:60]
                mode = str(body.get("mode") or "file")[:10]
                # سبب المكالمة اللي الكمبيوتر بيقوله — بيدخل سياق جلسة جيميني
                raw_brief = body.get("brief")
                if isinstance(raw_brief, dict):
                    brief = json.dumps(raw_brief, ensure_ascii=False)[:2000]
                else:
                    brief = str(raw_brief or "")[:600]
                voice = str(body.get("voice") or "")[:80]
                dur = float(body.get("dur") or 0)
                size = int(body.get("size") or 0)
                sha = str(body.get("sha256") or "")[:80]
                # المكالمة المباشرة مالهاش ملف صوت: الموبايل بيكلم جيميني بنفسه
                if mode != "direct" and (size <= 0 or size > MAX_AUDIO_BYTES):
                    return _err("حجم الصوت مش مقبول: %s" % size, 400, "size")
                call_id = "c_%d_%s" % (_now_ms(), self._rand(6))
                ts = _now_ms()
                ready = 1 if mode == "direct" else 0
                await db.prepare(
                    "INSERT INTO calls (id, ts, text, voice, dur, size, sha256,"
                    " caller, target, mode, brief, ready, state)"
                    " VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, 'new')"
                ).bind(call_id, ts, text, voice, dur, size, sha, caller, target,
                       mode, brief, ready).run()
                # تنضيف قديم — كتابة واحدة على الأكثر لكل مكالمة
                try:
                    cutoff = ts - CALL_TTL_SECONDS * 1000
                    await db.prepare("DELETE FROM calls WHERE ts < ?").bind(cutoff).run()
                    await db.prepare("DELETE FROM events WHERE ts < ?").bind(cutoff).run()
                except Exception:
                    pass
                return _json({"ok": True, "call_id": call_id, "ts": ts,
                              "upload": "%s/calls/%s/audio" % (API, call_id)})

            # ------------------------------------------------ رفع الصوت
            if rest.startswith("/calls/") and rest.endswith("/audio"):
                call_id = rest[len("/calls/"):-len("/audio")]
                if method == "PUT" or method == "POST":
                    data = await request.bytes()
                    size = len(data)
                    if size <= 0:
                        return _err("مفيش بايتات", 400, "empty")
                    if size > MAX_AUDIO_BYTES:
                        return _err("الملف كبير: %s" % size, 413, "size")
                    row = _row(await db.prepare(
                        "SELECT size, sha256, ready FROM calls WHERE id = ?"
                    ).bind(call_id).first())
                    if not row:
                        return _err("مفيش مكالمة بالمعرف ده", 404, "no_call")
                    want = int(row["size"] or 0)
                    if want and want != size:
                        return _err("الحجم مش مطابق: %s بدل %s" % (size, want), 400, "size")
                    info = await self._put_audio(call_id, data)
                    await db.prepare(
                        "UPDATE calls SET ready = 1 WHERE id = ?"
                    ).bind(call_id).run()
                    return _json({"ok": True, "call_id": call_id, "size": size,
                                  "kv": info})
                # GET — بينزّل الصوت
                raw = _py(await self.env.CALLS.get("a:" + call_id, "text"))
                try:
                    blob = base64.b64decode(raw or "")
                except Exception:
                    blob = b""
                if not blob:
                    return _err("الصوت لسه مجهزش", 404, "not_ready")
                return Response(blob, headers={
                    "content-type": "audio/wav",
                    "content-length": str(len(blob)),
                    "cache-control": "no-store",
                })

            # ------------------------------------------------ حالة المكالمة
            if rest.startswith("/calls/") and rest.endswith("/state"):
                call_id = rest[len("/calls/"):-len("/state")]
                if method == "POST":
                    body = await request.json()
                    state = str((body or {}).get("state") or "")[:40]
                    note = str((body or {}).get("note") or "")[:300]
                    if state not in ("ringing", "answered", "declined", "played",
                                     "failed", "answered_partial"):
                        return _err("حالة مش معروفة: %s" % state, 400, "state")
                    await self._state(db, call_id, state, note)
                    return _json({"ok": True, "call_id": call_id, "state": state})
                row = _row(await db.prepare(
                    "SELECT id, ts, state, state_ts, text FROM calls WHERE id = ?"
                ).bind(call_id).first())
                if not row:
                    return _err("مفيش مكالمة", 404, "no_call")
                return _json({"ok": True, "call": dict(row)})

            # ------------------------------------------------ قايمة المكالمات
            if rest == "/calls" and method == "GET":
                since = 0
                want_target = ""
                for part in query.split("&"):
                    if part.startswith("since="):
                        try:
                            since = int(part[6:])
                        except Exception:
                            since = 0
                    elif part.startswith("target="):
                        want_target = part[7:].replace("%20", " ")[:60]
                # أحدث ١٠ بعد الوقت المطلوب، وبعدين بترتيب تصاعدي — عشان
                # since=0 مايرجّعش أقدم ١٠ مكالمات ويسيب الجديدة بره.
                sql = ("SELECT * FROM (SELECT id, ts, text, voice, dur, size, sha256, state,"
                       " caller, target, mode, brief, transcript FROM calls WHERE ready = 1 AND ts > ?")
                args = [since]
                if want_target:
                    # المكالمة بترن على صاحبها بس: اللي مالوش target بيتبعت للكل،
                    # واللي ليه target بيتبعت للي اتكتب فيه بالظبط.
                    sql += " AND (target IS NULL OR target = '' OR target = ?)"
                    args.append(want_target)
                sql += " ORDER BY ts DESC LIMIT 10) ORDER BY ts ASC"
                stmt = db.prepare(sql).bind(*args)
                items = _rows(await stmt.all())
                return _json({"ok": True, "now": _now_ms(), "count": len(items),
                              "calls": items})

            return _err("not found", 404)
        except Exception as exc:
            return _err("خطأ في الريلاي: %s" % str(exc)[:200], 500, "server")

    async def _put_audio(self, call_id, data):
        """الصوت في KV — بنجرّب شكل الخيارات اللي الـruntime بيقبله، وبنقرا وراه."""
        key = "a:" + call_id
        blob = base64.b64encode(data).decode("ascii")
        modes = (("ttl_kw", lambda: self.env.CALLS.put(key, blob, expiration_ttl=CALL_TTL_SECONDS)),
                 ("ttl_obj", lambda: self.env.CALLS.put(key, blob, {"expirationTtl": CALL_TTL_SECONDS})),
                 ("plain", lambda: self.env.CALLS.put(key, blob)))
        info = {"errors": [], "mode": ""}
        for name, attempt in modes:
            try:
                await attempt()
                info["mode"] = name
                break
            except Exception as exc:
                info["errors"].append("%s:%s" % (name, str(exc)[:90]))
        try:
            back = await self.env.CALLS.get(key, "text")
            info["stored"] = len(base64.b64decode(_py(back) or ""))
        except Exception as exc:
            info["stored"] = -1
            info["errors"].append("get:%s" % str(exc)[:90])
        return info

    def _rand(self, n):
        import random
        return "".join(random.choice("abcdefghijklmnopqrstuvwxyz0123456789")
                       for _ in range(n))


_LANDING = """<!doctype html>
<html lang="ar" dir="rtl"><head><meta charset="utf-8">
<meta name="viewport" content="width=device-width,initial-scale=1">
<title>ريلاي تومة</title>
<style>
body{font-family:system-ui,Tahoma,sans-serif;background:#FEF7EF;color:#39461B;
margin:0;display:flex;min-height:100vh;align-items:center;justify-content:center}
.box{max-width:520px;padding:28px;line-height:1.9}
h1{font-size:20px;margin:0 0 12px}
code{background:#EBE3D6;padding:2px 6px;border-radius:6px;font-size:13px}
.muted{color:#7a7358;font-size:13px}
</style></head><body><div class="box">
<h1>ريلاي تومة الجانبي</h1>
<p>قناة تومة بين الكمبيوتر والموبايل. الصوت بيتبعت كملف كامل، مفيش باكتات في النص.</p>
<p class="muted">الحالة: <code>/api/v1/health</code> — كل المسارات تحت <code>/api/v1</code> ومحتاجة المفتاح.</p>
</div></body></html>
"""
