# تومة جانبي — toma-side

تطبيق أندرويد ناطق لتومة: الموبايل بيرن، ترد، وتومة بيتكلم معاك.

فيه مسارين للمكالمة:

1. **مكالمة مباشرة (الجديد)** — الموبايل بيكلم Gemini Live بنفسه، من غير كمبيوتر
   في النص. الصوت داخل 16kHz وخارج 24kHz، والبرسونا مصرية عامية.
2. **المسار القديم** — الريلاي بيوصّل الموبايل بالكمبيوتر (سوكيت) أو بينزّل ملف
   صوت كامل ويتشغّل. سايبينه كاحتياطي.

## اللي محتاج تعرفه بسرعة

- **اللغة:** كوتلن، من غير AndroidX (مفيش Gradle wrapper ومفيش مكتبات خارجية).
- **البناء:** `tools/build-apk.sh <versionCode> <versionName>` — بيستخدم
  `aapt2` و `kotlinc` و `d8` و `apksigner` من Android SDK + Kotlin compiler.
  شوف `tools/build-apk.sh` للخطوات بالتفصيل.
- **الريلاي:** Cloudflare Worker (Python) في `relay/worker.py`، والترانسبورت
  الحي (Durable Object, JavaScript) في `relay/live_worker.js`.
  - الريلاي: `https://toma-side.tom-salawat.workers.dev` — العقود في `relay/`.
  - الحي: `wss://toma-live.tom-salawat.workers.dev/ws`.
- **الكمبيوتر:** `pc/` فيها موديول الإرسال والمكالمة الحية، و`live/` فيها
  مرجع السيرفر والعميل اللي اتجرّب عليه الترانسبرت.
- **الـAPK الجاهز:** `docs/` (بيتنشر على GitHub Pages) — آخر إصدار في `docs/index.html`.

## اللي **مش** في الريبو (عن قصد)

- `keys/` — الـkeystore بتاع التوقيع وكلمة السر. لو محتاج تبني نسخة بتتثبّت
  فوق القديمة، لازم الـkeystore ده، وهو مش بيتنشر.
- `relay/.relay_key` — مفتاح الريلاي (سيكرت).
- `relay/metadata.json` — فيه قيم الـbindings وقت النشر.
- `dist/` — نسخ الـAPK القديمة.

## اللوج

كل حاجة بتتكتب بنفس شكل لوج تومة على الديسكتوب:

```
<YYYY-MM-DD HH:MM:SS> | TAG | detail | extra
```

`SIDE` لشاشة التطبيق والخدمة، `LIVE` للمكالمة الحية القديمة، `DIRECT` للمكالمة
المباشرة مع جيميني، `CRASH` لأي كراش. الملف: `<files>/logs/toma_side.log`.
