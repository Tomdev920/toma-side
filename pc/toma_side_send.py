# -*- coding: utf-8 -*-
"""تومة الجانبي — الطرف اللي على الكمبيوتر.

بياخد جملة، بيطلّعها بنفس مسار صوت تومة بالظبط (نفس edge-tts ونفس التطبيع لـ٨٥٪
اللي في toma_sip)، وبيبعت الملف كامل للريلاي. التطبيق على الموبايل بينزّله كامل
ويشغّله — مفيش باكتات صوت في النص عشان تتقطع.

الإعدادات: data/keys/toma_side.txt بنفس شكل sip.txt:

    relay_url=https://toma-side.tom-salawat.workers.dev
    relay_key=…
    user=toma-tom
    domain=sip.linphone.org
    target=tamermohamed

الاستخدام من سطر الأوامر:

    python toma_side_send.py "أهلاً يا تامر، أنا تومة."
    python toma_side_send.py --wav tone.wav          # ملف جاهز، من غير TTS
    python toma_side_send.py "نص" --wait 0            # مايستناش رد

ومن جوه تومة (سطر واحد بدل place_call):

    import toma_side_send
    ok, msg = toma_side_send.send(say, target=args.get("target"))

العقد نفسه اللي في relay/worker.py وفي تطبيق الأندرويد.
"""

import hashlib
import io
import json
import os
import struct
import sys
import time
import urllib.error
import urllib.request
import wave

DEFAULT_RELAY = "https://toma-side.tom-salawat.workers.dev"
SETTINGS_NAME = "toma_side.txt"
SEND_TIMEOUT = 45
STATE_WAIT = 90.0
POLL_EVERY = 1.5


# ------------------------------------------------------------------ الإعدادات
def settings_path():
    """data/keys/toma_side.txt — نفس فولدر sip.txt، ولو مش موجود نجرّب جنبنا."""
    try:
        import toma_config as tcfg
        return os.path.join(tcfg.keys_dir(), SETTINGS_NAME)
    except Exception:
        pass
    for base in (os.path.dirname(os.path.abspath(__file__)), os.getcwd()):
        cand = os.path.join(base, "data", "keys", SETTINGS_NAME)
        if os.path.isfile(cand):
            return cand
    here = os.path.dirname(os.path.abspath(__file__))
    return os.path.join(here, "data", "keys", SETTINGS_NAME)


def _clean(val):
    v = (val or u"").replace(u"\ufeff", u"").replace(u"\r", "").strip()
    for q in (u'"', u"'", u"\u201c", u"\u201d", u"\u2018", u"\u2019", u"`"):
        v = v.strip(q)
    return v.strip()


def settings():
    """(dict) — نفس قراءة sip.txt: key=value، تعليقات، تنصيص، BOM."""
    out = {"relay_url": DEFAULT_RELAY, "relay_key": "", "user": "toma-tom",
           "domain": "sip.linphone.org", "target": "tamermohamed", "have_file": False}
    path = settings_path()
    try:
        if os.path.isfile(path):
            out["have_file"] = True
            body = io.open(path, "r", encoding="utf-8", errors="replace").read()
            body = body.replace(u"\ufeff", "")
            for raw in body.splitlines():
                line = raw.replace("\r", "").strip()
                if not line or line.startswith("#") or line.startswith(";"):
                    continue
                if "=" not in line:
                    continue
                key, val = line.split("=", 1)
                key = key.strip().lower()
                if key in out:
                    out[key] = _clean(val)
    except Exception as exc:
        log("settings-failed", str(exc)[:80])
    out["relay_url"] = (out.get("relay_url") or DEFAULT_RELAY).rstrip("/")
    if not out.get("relay_key"):
        out["relay_key"] = os.environ.get("TOMA_SIDE_KEY", "").strip()
    return out


def log(kind, detail=u"", extra=u""):
    """نفس لوج تومة، عمود SIDE."""
    try:
        import toma_shared
        toma_shared.log_line("SIDE", detail or kind, extra)
    except Exception:
        try:
            sys.stderr.write(u"SIDE | %s | %s\n" % (kind, detail))
        except Exception:
            pass


# ------------------------------------------------------------------ الصوت
def wav_bytes(pcm16, rate):
    """PCM16 خام → ملف wav كامل (اللي الموبايل بينزّله ويشغّله زي ما هو)."""
    buf = io.BytesIO()
    with wave.open(buf, "wb") as w:
        w.setnchannels(1)
        w.setsampwidth(2)
        w.setframerate(int(rate))
        w.writeframes(pcm16)
    return buf.getvalue()


def normalize_pcm16(pcm, target=0.85, max_gain=8.0):
    """(bytes, gain) — نفس تطبيع تومة (٨٥٪ من المدى، سقف تكبير ٨×) بس على 16-bit.

    الديسكتوب بيطبّع على 8-bit بعد التحويل للمكالمة؛ هنا الصوت بيتسمع كامل
    16-bit، فبنطبّع على 16-bit بنفس النسبة وبنفس السقف — نفس مستوى الصوت
    اللي اتظبط في TOMA 29.
    """
    import array
    if not pcm:
        return pcm, 1.0
    a = array.array("h")
    a.frombytes(pcm[:len(pcm) - (len(pcm) % 2)])
    if not a:
        return pcm, 1.0
    peak = max(max(a), -min(a))
    if peak <= 0:
        return pcm, 1.0
    want = int(round(float(target) * 32767.0))
    gain = min(want / float(peak), float(max_gain))
    if gain <= 1.02:
        return pcm, 1.0
    for i in range(len(a)):
        v = int(round(a[i] * gain))
        a[i] = 32767 if v > 32767 else (-32768 if v < -32768 else v)
    return a.tobytes(), gain


def voice_wav(text):
    """(bytes, rate, voice) — نفس مسار تومة: edge-tts ثم تطبيع ٨٥٪ من المدى.

    بنستخدم voice_pcm نفسها من toma_sip، فالصوت والغلاف والتطبيع مطابقين
    للديسكتوب بالحرف — مش نسخة تانية من الكود.
    """
    import toma_sip
    got = toma_sip.voice_pcm(text)
    if isinstance(got, tuple) and len(got) == 3 and got[0] is None:
        # (None, None, path) — الصوت اتولد في ملف
        path = got[2]
        with wave.open(path, "rb") as w:
            rate = w.getframerate()
            pcm = w.readframes(w.getnframes())
        voice = os.path.basename(path)
        before = 0
        try:
            import array as _a
            arr = _a.array("h"); arr.frombytes(pcm)
            before = max(max(arr), -min(arr)) if arr else 0
        except Exception:
            pass
        pcm, gain = normalize_pcm16(pcm)
        after = 0
        try:
            import array as _a
            arr = _a.array("h"); arr.frombytes(pcm)
            after = max(max(arr), -min(arr)) if arr else 0
        except Exception:
            pass
        log("voice-level", u"16-bit | أعلى نقطة قبل %d%% | بعد %d%% | تكبير %.1f×"
            % (int(round(before / 327.67)), int(round(after / 327.67)), gain))
    else:
        pcm, rate = got[0], got[1]
        voice = getattr(toma_sip, "VOICE_NAME_EDGE", "edge")
    try:
        voice = str(toma_sip.edge_voice_name() or voice)
    except Exception:
        pass
    return wav_bytes(pcm, rate), int(rate), voice


# ------------------------------------------------------------------ الريلاي
def _req(cfg, path, method="GET", body=None, content_type="application/json",
         timeout=SEND_TIMEOUT):
    url = cfg["relay_url"] + path
    req = urllib.request.Request(url, data=body, method=method)
    req.add_header("X-Toma-Key", cfg.get("relay_key") or "")
    req.add_header("User-Agent", "TomaSide-PC/1.0")
    if body is not None:
        req.add_header("Content-Type", content_type)
    try:
        with urllib.request.urlopen(req, timeout=timeout) as resp:
            raw = resp.read()
            return resp.status, raw
    except urllib.error.HTTPError as exc:
        return exc.code, exc.read()
    except Exception as exc:
        return 0, str(exc).encode("utf-8", "replace")


def _json(raw):
    try:
        return json.loads(raw.decode("utf-8", "replace"))
    except Exception:
        return {}


def health(cfg=None):
    """(ok, نص) — الريلاي شغال ولا لأ، من غير مفتاح."""
    cfg = cfg or settings()
    code, raw = _req(cfg, "/api/v1/health", timeout=15)
    if code != 200:
        return False, u"الريلاي مش راد (HTTP %s): %s" % (code, raw[:120])
    data = _json(raw)
    return True, u"%s %s — %s" % (data.get("name"), data.get("version"),
                                  cfg["relay_url"])


def send(text=None, wav_path=None, target=None, wait=STATE_WAIT, quiet=False,
         mode="file"):
    """(ok, رسالة) — بيبعت مكالمة واحدة ويستنى الموبايل يرد.

    text: الجملة اللي تومة هيقولها (بتتولّد بنفس صوت تومة).
    wav_path: ملف جاهز بدل التوليد — للاختبار.
    wait: قد إيه نستنى حالة من الموبايل (ثانية). 0 = مانستناش.
    """
    cfg = settings()
    if not cfg.get("relay_key"):
        msg = (u"مفيش مفتاح للريلاي. حط relay_key في %s" % settings_path())
        log("not-ready", msg[:100])
        return False, msg
    ok, why = health(cfg)
    if not ok:
        log("relay-down", why[:120])
        return False, why

    if wav_path:
        try:
            with io.open(wav_path, "rb") as fh:
                data = fh.read()
        except Exception as exc:
            return False, u"مقدرتش أقرا الملف %s: %s" % (wav_path, exc)
        voice = os.path.basename(str(wav_path))
        dur = 0.0
        try:
            with wave.open(str(wav_path), "rb") as w:
                dur = w.getnframes() / float(w.getframerate() or 1)
        except Exception:
            pass
        say = text or u""
        log("voice-file", u"%s | %d بايت" % (voice, len(data)))
    else:
        say = (text or u"").strip() or u"أهلاً، أنا تومة."
        t0 = time.monotonic()
        try:
            data, rate, voice = voice_wav(say)
        except Exception as exc:
            log("voice-failed", str(exc)[:110])
            return False, u"توليد الصوت فشل: %s" % str(exc)[:110]
        dur = len(data) / float(rate * 2) if rate else 0.0
        log("voice-ready", u"%d بايت | %d هرتز | %.1f ثانية | %s | %.2f ث"
            % (len(data), rate, dur, voice, time.monotonic() - t0))

    sha = hashlib.sha256(data).hexdigest()
    meta = {"text": say, "voice": voice, "dur": round(dur, 2),
            "size": len(data), "sha256": sha,
            "caller": u"تومة",
            "mode": mode,
            "target": target or cfg.get("target") or u"tamermohamed"}
    code, raw = _req(cfg, "/api/v1/calls", "POST",
                     json.dumps(meta, ensure_ascii=False).encode("utf-8"))
    if code != 200:
        msg = u"الريلاي رفض المكالمة (HTTP %s): %s" % (code, raw[:140])
        log("post-failed", msg[:120])
        return False, msg
    call = _json(raw)
    call_id = call.get("call_id") or ""
    if not call_id:
        return False, u"الريلاي مردّش بمعرف مكالمة: %s" % (raw[:120])

    code, raw = _req(cfg, "/api/v1/calls/%s/audio" % call_id, "PUT", data,
                     content_type="audio/wav")
    if code != 200:
        msg = u"رفع الصوت فشل (HTTP %s): %s" % (code, raw[:140])
        log("upload-failed", msg[:120])
        return False, msg
    up = _json(raw)
    stored = (up.get("kv") or {}).get("stored")
    if stored is not None and int(stored) != len(data):
        msg = u"الملف اللي اتخزن مش مطابق: %s بدل %d" % (stored, len(data))
        log("upload-mismatch", msg[:120])
        return False, msg
    log("sent", u"%s | %d بايت | %s" % (call_id, len(data), sha[:12]))
    if not quiet:
        print(u"[OK] المكالمة اتبعتت: %s (%d بايت، %.1f ثانية صوت)"
              % (call_id, len(data), dur))

    if not wait:
        return True, u"المكالمة %s اتبعتت (من غير انتظار)" % call_id

    # بنستنى الموبايل: رن؟ رد؟ سمع؟ ولا فشل؟
    deadline = time.monotonic() + float(wait)
    last = u""
    while time.monotonic() < deadline:
        time.sleep(POLL_EVERY)
        code, raw = _req(cfg, "/api/v1/calls/%s/state" % call_id, timeout=15)
        if code != 200:
            continue
        state = (_json(raw).get("call") or {}).get("state") or ""
        if state != last:
            last = state
            log("state", u"%s | %s" % (call_id, state))
            if not quiet:
                print(u"   الحالة: %s" % state)
        if state in ("played", "declined", "failed"):
            break
    if last == "played":
        return True, u"وصلت للموبايل واتسمعت كاملة (%s)" % call_id
    if last == "answered":
        return True, u"اترد عليها وبيتشغّل الصوت (%s)" % call_id
    if last == "declined":
        return False, u"الموبايل رفض المكالمة (%s)" % call_id
    if last == "failed":
        return False, u"الموبايل قال إن فيه مشكلة (%s)" % call_id
    return True, (u"اتبعتت (%s) بس مفيش تأكيد من الموبايل في %d ثانية — "
                  u"آخر حالة: %s" % (call_id, int(wait), last or u"مفيش"))


def send_live(text=None, target=None, wait=60.0, on_phone_audio=None,
              next_agent_audio=None, on_detach=None, on_attach=None,
              url=None, quiet=False):
    """(ok, رسالة) — مكالمة حية: بنعلن المكالمة، ولما الموبايل يرد بندخل القناة.

    الملف اللي بيتبعت هنا مش صوت: فريم سكوت واحد، عشان الريلاي يعلّم المكالمة
    جاهزة. الموبايل في وضع المكالمة الحية مش بينزّل حاجة — بيفتح السوكيت.
    """
    import toma_side_live as live_mod

    cfg = settings()
    if not cfg.get("relay_key"):
        return False, u"مفيش مفتاح للريلاي"
    ok, why = health(cfg)
    if not ok:
        return False, why

    placeholder = b"\x00" * 320
    meta = {"text": (text or u"مكالمة حية").strip(), "voice": "live", "dur": 0.0,
            "size": len(placeholder),
            "sha256": hashlib.sha256(placeholder).hexdigest(),
            "caller": u"تومة", "mode": "live",
            "target": target or cfg.get("target") or u"tamermohamed"}
    code, raw = _req(cfg, "/api/v1/calls", "POST",
                     json.dumps(meta, ensure_ascii=False).encode("utf-8"))
    if code != 200:
        return False, u"الريلاي رفض المكالمة (HTTP %s): %s" % (code, raw[:120])
    call_id = _json(raw).get("call_id") or ""
    code, raw = _req(cfg, "/api/v1/calls/%s/audio" % call_id, "PUT", placeholder,
                     content_type="audio/wav")
    if code != 200:
        return False, u"تجهيز المكالمة فشل (HTTP %s)" % code
    log("live-posted", call_id)
    if not quiet:
        print(u"[OK] مكالمة حية معلنة: %s — مستني يرد" % call_id)

    # بنستنى الرد: وقتها بس بنفتح السوكيت (قبل الرد مفيش حد يسمع)
    deadline = time.monotonic() + float(wait)
    answered = False
    while time.monotonic() < deadline:
        time.sleep(1.0)
        code, raw = _req(cfg, "/api/v1/calls/%s/state" % call_id, timeout=15)
        if code != 200:
            continue
        state = (_json(raw).get("call") or {}).get("state") or ""
        if state == "answered":
            answered = True
            break
        if state in ("declined", "failed"):
            return False, u"الموبايل %s" % state
    if not answered:
        return False, u"محدش رد على المكالمة الحية في %d ثانية" % int(wait)

    if not quiet:
        print(u"[OK] اترد عليها — بفتح قناة الصوت")
    call = live_mod.LiveCall(on_phone_audio=on_phone_audio,
                             next_agent_audio=next_agent_audio,
                             url=url or cfg.get("live_url") or live_mod.DEFAULT_URL,
                             on_detach=on_detach, on_attach=on_attach)
    call.start()
    log("live-open", call_id)
    try:
        while time.monotonic() < deadline + 600:
            time.sleep(1.0)
            code, raw = _req(cfg, "/api/v1/calls/%s/state" % call_id, timeout=15)
            state = (_json(raw).get("call") or {}).get("state") or ""
            if state in ("played", "declined", "failed"):
                break
    finally:
        call.stop()
        log("live-closed", u"%s | up=%d down=%d dropped=%d"
            % (call_id, call.frames_up, call.frames_down, call.dropped))
    return True, u"المكالمة الحية قفلت (%s) — طالع %d نازل %d" % (
        call_id, call.frames_up, call.frames_down)


def main(argv):
    args = list(argv[1:])
    wait = STATE_WAIT
    live = False
    wav = None
    quiet = False
    words = []
    i = 0
    while i < len(args):
        a = args[i]
        if a in ("--wav", "--file") and i + 1 < len(args):
            wav = args[i + 1]
            i += 2
            continue
        if a == "--wait" and i + 1 < len(args):
            try:
                wait = float(args[i + 1])
            except Exception:
                pass
            i += 2
            continue
        if a == "--live":
            live = True
            i += 1
            continue
        if a == "--quiet":
            quiet = True
            i += 1
            continue
        if a in ("--health", "--check"):
            ok, msg = health()
            print(u"[%s] %s" % ("OK" if ok else "FAILED", msg))
            return 0 if ok else 1
        if a in ("-h", "--help"):
            print(__doc__)
            return 0
        words.append(a)
        i += 1
    text = u" ".join(words).strip()
    if not text and not wav:
        print(__doc__)
        return 2
    if live:
        ok, msg = send_live(text or None, wait=wait if wait else 60.0, quiet=quiet)
        print(u"[%s] %s" % ("OK" if ok else "FAILED", msg))
        return 0 if ok else 1
    ok, msg = send(text or None, wav_path=wav, wait=wait, quiet=quiet)
    print(u"[%s] %s" % ("OK" if ok else "FAILED", msg))
    return 0 if ok else 1


if __name__ == "__main__":
    sys.exit(main(sys.argv))
