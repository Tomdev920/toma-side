# -*- coding: utf-8 -*-
"""مكالمة تومة الحية من الكمبيوتر — بيتنادى من live-call.bat بدوسة واحدة.

بيعمل حاجة واحدة: بيفتح القناة الحية، بيعلن مكالمة للموبايل، بيستنى الرد،
وبعدها بيوصّل الصوت. مابيسألش عن أي حاجة (المفتاح محفوظ في
data\\keys\\toma_side.txt من test-side.bat).
"""
import io
import os
import sys
import time
import wave

HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, HERE)
try:
    sys.stdout.reconfigure(encoding="utf-8", errors="replace")
except Exception:
    pass

import toma_side_send as ts
import toma_side_live as live_mod


def say(text=u""):
    print(text, flush=True)


def open_audio():
    """(تشغيل, فريم من المايك, إغلاق) — وضع الجسر لحد ما التعديل في تومة يتعمل.

    الصوت الجاي من الموبايل بيتشغّل على سماعة الكمبيوتر، والمايك بتاع الكمبيوتر
    هو اللي بيرفع للموبايل. ده جسر صوتي حقيقي (زي سبيكر فون) — مش بديل عن
    ربط تومة نفسه، وبنقول ده في الشاشة واللوج.
    """
    try:
        import sounddevice as sd
        import numpy as np
    except Exception as exc:
        say(u"مفيش sounddevice/numpy على البايثون ده (%s) — الصوت المحلي مش هيشتغل."
            % exc.__class__.__name__)
        return None, None, None

    import queue
    q = queue.Queue(maxsize=60)

    try:
        out = sd.OutputStream(samplerate=8000, channels=1, dtype="int16", blocksize=160)
        out.start()
    except Exception as exc:
        say(u"سماعة الكمبيوتر مش جاهزة: %s" % str(exc)[:80])
        return None, None, None

    def mic_cb(indata, frames, time_info, status):
        try:
            q.put_nowait(bytes(indata))
        except Exception:
            pass

    try:
        inp = sd.InputStream(samplerate=8000, channels=1, dtype="int16",
                             blocksize=160, callback=mic_cb)
        inp.start()
    except Exception as exc:
        say(u"مايك الكمبيوتر مش جاهز: %s" % str(exc)[:80])
        try:
            out.stop(); out.close()
        except Exception:
            pass
        return None, None, None

    def play(payload):
        try:
            out.write(np.frombuffer(payload, dtype="int16").reshape(-1, 1))
        except Exception:
            pass

    def next_frame():
        try:
            return q.get_nowait()
        except Exception:
            return None

    def close():
        for dev in (inp, out):
            try:
                dev.stop(); dev.close()
            except Exception:
                pass

    return play, next_frame, close


def main():
    say(u"=== مكالمة تومة الحية ===")
    cfg = ts.settings()
    if not cfg.get("relay_key"):
        say(u"مفيش مفتاح للريلاي — شغّل test-side.bat مرة واحدة الأول (هو اللي بيحفظه).")
        return 1
    ok, why = ts.health(cfg)
    if not ok:
        say(u"الريلاي مش راد: %s" % why)
        return 1
    say(u"متصل بالسيرفر: %s" % cfg["relay_url"])

    play, next_frame, close_audio = open_audio()
    if play:
        say(u"وضع الجسر: سماعة الكمبيوتر بتسمّع الموبايل، ومايك الكمبيوتر بيرفع للموبايل.")
    heard = {"n": 0}

    def on_phone_audio(payload):
        heard["n"] += 1
        if play:
            play(payload)

    def on_detach():
        say(u"وضع المكالمة: الصوت المحلي لتومة لازم يتقفل (بيتظبط من toma_desktop.py).")

    def on_attach():
        say(u"رجّعت الصوت المحلي.")

    say(u"بعلن مكالمة للموبايل…")
    ok, msg = ts.send_live(u"مكالمة حية من تومة", wait=90,
                           on_phone_audio=on_phone_audio,
                           next_agent_audio=next_frame,
                           on_detach=on_detach, on_attach=on_attach,
                           quiet=True)
    if close_audio:
        close_audio()
    if ok:
        say(u"التليفون اتصل — الصوت شغال.")
        say(msg)
    else:
        say(u"المكالمة ماحصلتش: %s" % msg)
        return 1
    return 0


if __name__ == "__main__":
    try:
        code = main()
    except KeyboardInterrupt:
        say(u"اتقفلت بالإيد.")
        code = 0
    except Exception as exc:
        say(u"حصل خطأ: %s" % str(exc)[:200])
        code = 1
    sys.exit(code)
