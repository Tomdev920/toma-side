# ريلاي المكالمة الحية (WebSocket)

`live_worker.js` — طبقة النقل بس، على نفس حساب Cloudflare بتاع المشروع.
Durable Object واحد (`Room`) بيقبل سوكيتين (pc و phone)، بيوصّل الفريمات بينهم،
وبيحتفظ بآخر ١٠٠ فريم (٢ ثانية) لكل اتجاه عشان اللي يتقطع يكمّل.

المرجع البايثوني اللي بيتختبر محليًا: `../live/server.py` — نفس العقد بالحرف.

## النشر

```bash
# أول مرة
metadata='{"main_module":"live_worker.js","compatibility_date":"2026-12-28",
 "bindings":[{"type":"durable_object_namespace","name":"ROOM","class_name":"Room"}],
 "migrations":{"new_tag":"v1","new_sqlite_classes":["Room"]}}'
curl -X PUT "https://api.cloudflare.com/client/v4/accounts/$A/workers/scripts/toma-live" \
  -H "Authorization: Bearer $TOKEN" \
  -F "metadata=$metadata;type=application/json" \
  -F "live_worker.js=@live_worker.js;type=application/javascript+module"
# أي نشر بعده: migrations = {"old_tag":"v1","new_tag":"v1"}
curl -X POST ".../workers/scripts/toma-live/subdomain" -d '{"enabled":true}'
```

## العقد

```
wss://toma-live.tom-salawat.workers.dev/ws
أول رسالة: {"role":"pc"|"phone","room":"default","resume_from":<seq>}
الرد:       {"t":"hello","role":...,"peer":<bool>,"replayed":<n>}
فريم:       1 بايت نوع + 4 بايت seq (LE) + الصوت
            1 = موبايل → كمبيوتر ، 2 = كمبيوتر → موبايل ، 3 = تحكم JSON
```

- `resume_from=0` معناها مكالمة جديدة: الباك لوج بيتشال، فمفيش صوت قديم بيتكرر.
- إعادة التوصيل بتبعت آخر seq وصل، والسيرفر يبعت اللي فات.

## النتائج المقيسة (٢٩ ديسمبر)

| الحالة | نازل | طالع | مقطوع | أقصى بافر |
|---|---|---|---|---|
| نضيف | ٢٧٨/٢٧٨ فريم | ٢٧٨/٢٧٨ فريم | ٠ | ١٤٠ مللي |
| ٣٠٠ مللي جيتر + قطع ثانية | ٢٨٠ فريم (٥٤ منهم إعادة إرسال) | ٢٢٣ (الثانية المقطوعة مش بتتبعت) | ٤٢ (drop-oldest) | ٢٤٠ مللي |
