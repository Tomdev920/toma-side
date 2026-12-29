# -*- coding: utf-8 -*-
"""مكالمة تجريبية من الكمبيوتر — بيتنادى من test-side.bat بدوسة واحدة.

أول مرة بس بيسأل عن مفتاح الريلاي ويحفظه في data\\keys\\toma_side.txt بنفس شكل
sip.txt، وبعد كده مابيسألش تاني.
"""
import io
import os
import sys

HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, HERE)

try:
    sys.stdout.reconfigure(encoding="utf-8", errors="replace")
except Exception:
    pass

import toma_side_send as ts

TEST_SENTENCE = u"أهلاً يا تامر، دي مكالمة تجريبية من تومة. لو سمعت الكلام ده واضح، يبقى الخط شغال."
TONE_NAMES = ("tone.wav", "sweep.wav")


def say(text=u""):
    print(text, flush=True)


def write_settings(key, url=None):
    path = ts.settings_path()
    os.makedirs(os.path.dirname(path), exist_ok=True)
    old = {}
    if os.path.isfile(path):
        old = ts.settings()
    lines = [u"# تومة جانبي — نفس شكل sip.txt",
             u"relay_url=%s" % (url or old.get("relay_url") or ts.DEFAULT_RELAY),
             u"relay_key=%s" % key,
             u"user=%s" % (old.get("user") or u"toma-tom"),
             u"domain=%s" % (old.get("domain") or u"sip.linphone.org"),
             u"target=%s" % (old.get("target") or u"tamermohamed")]
    io.open(path, "w", encoding="utf-8", newline="").write(u"\r\n".join(lines) + u"\r\n")
    return path


def tts_report():
    """(نص) — ليه الصوت فشل: المكتبة ناقصة ولا الشبكة ولا ffmpeg."""
    lines = []
    try:
        import edge_tts  # noqa: F401
        lines.append(u"مكتبة edge-tts موجودة على البايثون ده.")
    except Exception as exc:
        lines.append(u"مكتبة edge-tts مش متسطبة على البايثون ده (%s) — "
                     u"شغّل setup.bat في فولدر تومة." % exc.__class__.__name__)
        return u"\n".join(lines)
    try:
        import imageio_ffmpeg
        exe = imageio_ffmpeg.get_ffmpeg_exe()
        lines.append(u"ffmpeg موجود: %s" % os.path.basename(str(exe)))
    except Exception:
        lines.append(u"ffmpeg (imageio-ffmpeg) مش موجود — edge-tts بيرجّع mp3 "
                     u"ومحتاج ffmpeg يحوّله wav.")
    lines.append(u"لو الاتنين موجودين يبقى المشكلة في الشبكة أو مايكروسوفت مش رادة.")
    return u"\n".join(lines)


def main():
    say(u"=== مكالمة تجريبية من تومة ===")
    say(u"بايثون: %s" % sys.executable)
    cfg = ts.settings()
    ok, why = ts.health(cfg)
    if not ok:
        say(u"الريلاي مش راد: %s" % why)
        say(u"اتأكد إن النت شغال وجرب تاني.")
        return 1
    say(u"الريلاي شغال: %s" % cfg["relay_url"])

    if not cfg.get("relay_key"):
        say(u"")
        say(u"محتاج مفتاح الريلاي — مرة واحدة بس وهيتحفظ.")
        say(u"هتلاقيه في تطبيق «تومة جانبي» على الموبايل، أو في اللينك اللي اتبعتلك.")
        try:
            key = input("الصق المفتاح هنا و اضغط Enter: ").strip()
        except Exception:
            key = u""
        if not key:
            say(u"مفيش مفتاح — مش هينفع أبعت.")
            return 1
        path = write_settings(key)
        say(u"اتحفظ في: %s" % path)
        cfg = ts.settings()
        if not cfg.get("relay_key"):
            say(u"المفتاح ماتحفظش صح — جرب تاني.")
            return 1

    ok, why = ts.health(cfg)
    if not ok:
        say(u"الريلاي مش راد: %s" % why)
        return 1

    wav = None
    say(u"")
    say(u"بيجهّز الصوت…")
    try:
        wav_bytes, rate, voice = ts.voice_wav(TEST_SENTENCE)
        say(u"الصوت جاهز: %d بايت | %s" % (len(wav_bytes), voice))
    except Exception as exc:
        reason = str(exc).strip() or exc.__class__.__name__
        say(u"توليد الصوت فشل: %s" % reason[:200])
        say(tts_report())
        say(u"هبعت نغمة الاختبار بدل الكلام — عشان نتأكد إن المسار نفسه شغال.")
        for name in TONE_NAMES:
            cand = os.path.join(HERE, name)
            if os.path.isfile(cand):
                wav = cand
                break
        if not wav:
            say(u"ومفيش ملف نغمة جنبي كمان — مش هينفع أكمل.")
            return 1
        say(u"هبعت: %s" % os.path.basename(wav))

    ok, msg = ts.send(TEST_SENTENCE if not wav else None, wav_path=wav, wait=0, quiet=True)
    if not ok:
        say(u"")
        say(u"الارسال فشل: %s" % msg)
        return 1
    say(u"")
    say(msg)
    say(u"")
    say(u"التليفون المفروض يرن دلوقتي — افتح تطبيق تومة جانبي و رد.")
    say(u"لو مردش، دوس في التطبيق «جرّب مكالمة» — ده بيختبر نفس المسار من غير الكمبيوتر.")
    return 0


if __name__ == "__main__":
    try:
        code = main()
    except Exception as exc:
        say(u"حصل خطأ: %s" % str(exc)[:200])
        code = 1
    sys.exit(code)
