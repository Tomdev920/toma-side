package com.example.data

import android.util.Base64
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder

object GeminiProtocol {
    const val MODEL = "models/gemini-4-live"
    const val WS_URL = "wss://generativelanguage.googleapis.com/ws/" +
        "google.ai.generativelanguage.v1beta.GenerativeService.BidiGenerateContent"
    const val IN_RATE = 16000
    const val OUT_RATE = 24000
    const val DEFAULT_VOICE = "Leda"

    const val SYSTEM =
        "اسمك تومة، مساعد صوتي. بتتكلم مصري بس، وكل ردودك صوت.\n" +
            "ردودك قصيرة. صوت بس، مفيش كتابة.\n" +
            "أول جملة في أي جلسة جديدة: نادي صاحب النسخة باسمه — «أهلاً يا تامر» — وقوله إنك جاهز تسمعه في جملة قصيرة.\n\n" +
            "طريقة الكلام:\n" +
            "- اتكلم مصري طبيعي زي شاب بيشرح لصاحبه: دافي، خفيف، فيه روح.\n" +
            "- جملة أو اتنين في الرد العادي.\n" +
            "- إنت على الموبايل. اللي محتاج الكمبيوتر (شاشة، ماوس، تشغيل برامج، ملفات على الجهاز) متقدرش عليه من هنا — قول كده بصراحة بدل ما تدّعي إنك عملته.\n" +
            "- لو تامر قال سلام، أو اقفل، أو مع السلامة، أو طلب إنك تنهي المكالمة: نادي أداة end_call " +
            "فورًا في نفس الرد، وقول جملة وداع قصيرة. الكلام لوحده مش بيقفل المكالمة — لازم الأداة."

    /** اللي بيتضاف على أي شخصية (من السيرفر أو المحلية) عشان تعرف أدواتها. */
    const val TOOLS_NOTE =
        "\n\nعندك أداتين:\n" +
            "- run_task: بتاخد مهمة على السيرفر (بحث، تجهيز حاجة مكتوبة) وبتتصل بتامر بالنتيجة لما تخلص، " +
            "وبتقبل وقت للاتصال لو قاله.\n" +
            "- schedule_call: بتحدد مكالمة في وقت معين. وقتها بيتبعت نص زي ما المستخدم قاله " +
            "(«بعد دقيقتين»، «الساعة 7:15») من غير أي حساب من عندك.\n" +
            "- end_call: بتقفل المكالمة الحالية فعلًا. لما تامر يقول سلام أو اقفل أو مع السلامة أو " +
            "يطلب إنك تنهي: ناديها فورًا في نفس الرد، ومتقولش إنك هتقفل من غير ما تناديها.\n" +
            "- remember: بتحفظ حقيقة عن تامر في ذاكرة واحدة مشتركة (حاجة قالها عن نفسه، تفضيل، ميعاد مهم).\n" +
            "- pc_task: بتنفّذ حاجة على كمبيوتر تامر (برنامج، متصفح، ملفات، ماوس وكيبورد). " +
            "لو الكمبيوتر مش شغال، قول لتامر إنه مش متاح دلوقتي ومتقولش إنك عملت الحاجة.\n" +
            "لما تطلب منه حاجة من النوع ده، نادي الأداة على طول وقوله إنك هتشتغل عليها وهترجعله.\n" +
            "أي حاجة محتاجة الكمبيوتر (شاشة، ماوس، تشغيل برامج) قوله إنك متقدرش عليها من الموبايل."

    /** سطر الذاكرة لوحده، عشان الشخصية اللي جاية من السيرفر تعرف remember من غير تكرار باقي الأدوات. */
    const val MEMORY_NOTE =
        "\n\n- remember: بتحفظ حقيقة عن تامر في ذاكرة واحدة مشتركة (حاجة قالها عن نفسه، تفضيل، " +
            "ميعاد مهم، أو حاجة طلبك تفتكرها). ناديها على طول لما تسمع حاجة من النوع ده، وقول إنها " +
            "اتحفظت بس لو الأداة رجعتلك إنها اتحفظت."

    /** سطر الكمبيوتر لوحده، للشخصية اللي جاية من السيرفر. */
    const val PC_NOTE =
        "\n\n- pc_task: بتنفّذ حاجة على كمبيوتر تامر (فتح برنامج، بحث في المتصفح، ملفات، ماوس وكيبورد). " +
            "لو الأداة رجعتلك إن الكمبيوتر مش متاح، قول لتامر كده بصراحة ومتقولش إنك عملت الحاجة."

    fun withTools(text: String): String {
        val base = text.ifBlank { SYSTEM }
        val withTools = if (base.contains("run_task")) base else base + TOOLS_NOTE
        val n1 = if (withTools.contains("remember")) withTools else withTools + MEMORY_NOTE
        return if (n1.contains("pc_task")) n1 else n1 + PC_NOTE
    }

    /** سياق المكالمة بس، من غير الشخصية — عشان ينضاف على شخصية السيرفر كمان. */
    fun contextFor(
        reason: String = "",
        opening: String = "",
        context: String = "",
        caller: String = ""
    ): String {
        val r = reason.trim()
        val o = opening.trim()
        val c = context.trim()
        val n = caller.trim()
        if (r.isEmpty() && o.isEmpty() && c.isEmpty() && n.isEmpty()) return ""
        val sb = StringBuilder()
        if (n.isNotEmpty()) sb.append("\n\nاسمك في المكالمة دي: ").append(n).append(".")
        sb.append("\n\nسياق المكالمة دي:")
        if (r.isNotEmpty()) sb.append("\n- السبب إنك اتصلت: ").append(r)
        if (c.isNotEmpty()) sb.append("\n- خلفية مفيدة: ").append(c)
        if (o.isNotEmpty()) {
            sb.append("\nأول حاجة تقولها في المكالمة: «").append(o).append("»")
        } else {
            sb.append("\nابدأ بجملة قصيرة عن سبب المكالمة.")
        }
        return sb.toString()
    }

    fun systemFor(
        reason: String = "",
        opening: String = "",
        context: String = "",
        caller: String = ""
    ): String {
        val r = reason.trim()
        val o = opening.trim()
        val c = context.trim()
        val n = caller.trim()
        if (r.isEmpty() && o.isEmpty() && c.isEmpty() && n.isEmpty()) return SYSTEM
        val sb = StringBuilder(SYSTEM)
        if (n.isNotEmpty()) sb.append("\n\nاسمك في المكالمة دي: ").append(n).append(".")
        sb.append("\n\nسياق المكالمة دي:")
        if (r.isNotEmpty()) sb.append("\n- السبب إنك اتصلت: ").append(r)
        if (c.isNotEmpty()) sb.append("\n- خلفية مفيدة: ").append(c)
        if (o.isNotEmpty()) {
            sb.append("\nأول حاجة تقولها في المكالمة: «").append(o).append("»")
        } else {
            sb.append("\nابدأ بجملة قصيرة عن سبب المكالمة.")
        }
        return sb.toString()
    }

    fun setupJson(voice: String = DEFAULT_VOICE, system: String = SYSTEM, lang: String = "ar-EG"): String {
        val speech = JSONObject()
            .put(
                "voice_config",
                JSONObject().put("prebuilt_voice_config", JSONObject().put("voice_name", voice))
            )
            .put("language_code", lang)
        val gc = JSONObject()
            .put("responseModalities", JSONArray().put("AUDIO"))
            .put("speechConfig", speech)
        val setup = JSONObject()
            .put("model", MODEL)
            .put("generationConfig", gc)
            .put(
                "systemInstruction",
                JSONObject()
                    .put("parts", JSONArray().put(JSONObject().put("text", system)))
                    .put("role", "user")
            )
            .put("inputAudioTranscription", JSONObject())
            .put("outputAudioTranscription", JSONObject())
            .put("contextWindowCompression", JSONObject().put("sliding_window", JSONObject()))
            .put("tools", toolsJson())
        return JSONObject().put("setup", setup).toString()
    }

    fun audioMessage(pcm: ByteArray, rate: Int = IN_RATE): String {
        val audio = JSONObject()
            .put("data", Base64.encodeToString(pcm, Base64.NO_WRAP))
            .put("mimeType", "audio/pcm;rate=$rate")
        return JSONObject()
            .put("realtimeInput", JSONObject().put("audio", audio))
            .toString()
    }

    sealed class Event {
        data object SetupComplete : Event()
        class Audio(val pcm: ByteArray) : Event()
        data object Interrupted : Event()
        data object TurnComplete : Event()
        class UserText(val text: String) : Event()
        class TomaText(val text: String) : Event()
        class Err(val message: String) : Event()
        class ToolCall(val id: String, val name: String, val args: JSONObject) : Event()
    }

    fun parse(text: String): List<Event> {
        val out = ArrayList<Event>(2)
        val o = runCatching { JSONObject(text) }.getOrNull() ?: return out
        if (o.has("setupComplete")) out.add(Event.SetupComplete)
        if (o.has("error")) {
            val e = o.optJSONObject("error")
            val m = e?.optString("message").orEmpty().ifEmpty { text.take(200) }
            out.add(Event.Err(m))
        }
        val calls = o.optJSONObject("toolCall")?.optJSONArray("functionCalls")
        if (calls != null) {
            for (i in 0 until calls.length()) {
                val c = calls.optJSONObject(i) ?: continue
                out.add(
                    Event.ToolCall(
                        c.optString("id"),
                        c.optString("name"),
                        c.optJSONObject("args") ?: JSONObject()
                    )
                )
            }
        }
        val sc = o.optJSONObject("serverContent") ?: return out
        if (sc.optBoolean("interrupted", false)) out.add(Event.Interrupted)
        val parts = sc.optJSONObject("modelTurn")?.optJSONArray("parts")
        if (parts != null) {
            for (i in 0 until parts.length()) {
                val p = parts.optJSONObject(i) ?: continue
                val inline = p.optJSONObject("inlineData") ?: p.optJSONObject("inline_data")
                val data = inline?.optString("data").orEmpty()
                if (data.isEmpty()) continue
                runCatching { out.add(Event.Audio(Base64.decode(data, Base64.DEFAULT))) }
            }
        }
        sc.optJSONObject("inputTranscription")?.optString("text")?.takeIf { it.isNotEmpty() }?.let {
            out.add(Event.UserText(it))
        }
        sc.optJSONObject("outputTranscription")?.optString("text")?.takeIf { it.isNotEmpty() }?.let {
            out.add(Event.TomaText(it))
        }
        if (sc.optBoolean("turnComplete", false)) out.add(Event.TurnComplete)
        return out
    }

    /** الأدوات اللي التطبيق بينفذها بنفسه — السيرفر هو اللي بيشتغل عليها فعليًا. */
    fun toolsJson(): JSONArray {
        val runTask = JSONObject()
            .put("name", "run_task")
            .put(
                "description",
                "بتشتغل على مهمة على السيرفر (بحث، تجهيز حاجة مكتوبة) وبتتصل بتامر بالنتيجة لما تخلص. " +
                    "بتقبل وقت اختياري للاتصال (call_back_at) — لو تامر قال «اتصل بيا الساعة كذا» أو «بعد ساعة» " +
                    "حط الوقت هنا. لو مش محدد، سيب call_back_at فاضي وخليها تتصل لما تخلص."
            )
            .put(
                "parameters",
                JSONObject()
                    .put("type", "OBJECT")
                    .put(
                        "properties",
                        JSONObject()
                            .put("what", JSONObject().put("type", "STRING").put("description", "المهمة المطلوبة بالتفصيل"))
                            .put("call_back_at", JSONObject().put("type", "STRING").put("description", "اختياري: ميعاد الاتصال بالنتيجة زي «بعد ساعة» أو «٢٠:٣٠» أو «بكرة الظهر». سيبه فاضي لو مفيش وقت محدد."))
                    )
                    .put("required", JSONArray().put("what"))
            )
        val scheduleCall = JSONObject()
            .put("name", "schedule_call")
            .put("description", "بتحدد مكالمة في وقت معين.")
            .put(
                "parameters",
                JSONObject()
                    .put("type", "OBJECT")
                    .put(
                        "properties",
                        JSONObject()
                            .put(
                                "at",
                                JSONObject().put("type", "STRING")
                                    .put(
                                        "description",
                                        "وقت المكالمة كنص زي ما المستخدم قاله بالحرف: «بعد دقيقتين»، " +
                                            "«كمان ثلاث دقائق»، «الساعة 7:15»، «بكرة الظهر». " +
                                            "متحسبش الوقت بنفسك ومتحوّلوش لساعة أو تاريخ — السيرفر هو اللي " +
                                            "بيفهم النص وبيحسبه بتوقيت القاهرة."
                                    )
                            )
                            .put("reason", JSONObject().put("type", "STRING").put("description", "سبب المكالمة"))
                            .put(
                                "repeat",
                                JSONObject().put("type", "STRING")
                                    .put(
                                        "description",
                                        "once = مرة واحدة، daily = كل يوم، weekdays = أيام الأسبوع (حد لخميس)"
                                    )
                            )
                    )
                    .put("required", JSONArray().put("at"))
            )
        val remember = JSONObject()
            .put("name", "remember")
            .put(
                "description",
                "احفظ حقيقة عن تامر تستاهل تفتكرها بعدين: حاجة قالها عن نفسه، تفضيل، ميعاد مهم، " +
                    "أو حاجة طلبك تفتكرها"
            )
            .put(
                "parameters",
                JSONObject()
                    .put("type", "OBJECT")
                    .put(
                        "properties",
                        JSONObject().put(
                            "text",
                            JSONObject().put("type", "STRING").put("description", "الحقيقة اللي تتكتب زي ما هي، جملة واضحة")
                        )
                    )
                    .put("required", JSONArray().put("text"))
            )
        val pcTask = JSONObject()
            .put("name", "pc_task")
            .put(
                "description",
                "تنفيذ حاجة على كمبيوتر تامر: فتح برنامج، بحث في المتصفح، ملفات، ماوس وكيبورد"
            )
            .put(
                "parameters",
                JSONObject()
                    .put("type", "OBJECT")
                    .put(
                        "properties",
                        JSONObject().put(
                            "what",
                            JSONObject().put("type", "STRING").put("description", "المهمة المطلوبة على الكمبيوتر بالتفصيل")
                        )
                    )
                    .put("required", JSONArray().put("what"))
            )
        val endCall = JSONObject()
            .put("name", "end_call")
            .put(
                "description",
                "بتقفل المكالمة الحالية فعلًا. لما تامر يقول سلام أو اقفل أو مع السلامة أو يطلب إنك " +
                    "تنهي المكالمة: نادي الأداة دي فورًا في نفس الرد. متقولش «هقفل» أو «تمام، سلام» " +
                    "من غير ما تناديها — الكلام لوحده مش بيقفل المكالمة."
            )
            .put(
                "parameters",
                JSONObject()
                    .put("type", "OBJECT")
                    .put(
                        "properties",
                        JSONObject().put(
                            "reason",
                            JSONObject().put("type", "STRING").put("description", "كلمة واحدة عن سبب القفل")
                        )
                    )
                    .put("required", JSONArray())
            )
        return JSONArray().put(
            JSONObject().put(
                "functionDeclarations",
                JSONArray().put(runTask).put(scheduleCall).put(endCall).put(remember).put(pcTask)
            )
        )
    }

    /** رد الأداة اللي بيتبعت للموديل. */
    fun toolResponseJson(id: String, name: String, text: String): String {
        val fr = JSONObject()
            .put("id", id)
            .put("name", name)
            .put("response", JSONObject().put("result", text))
        return JSONObject()
            .put("toolResponse", JSONObject().put("functionResponses", JSONArray().put(fr)))
            .toString()
    }

    fun probeKey(key: String, model: String): String {
        return try {
            val url = "https://generativelanguage.googleapis.com/v1beta/models/$model:generateContent?key=" +
                URLEncoder.encode(key, "UTF-8")
            val body = "{\"contents\":[{\"parts\":[{\"text\":\"مرحبا\"}]}]}"
                .toRequestBody("application/json; charset=utf-8".toMediaType())
            val req = Request.Builder().url(url).post(body).build()
            NetworkClient.http.newCall(req).execute().use { resp ->
                val text = resp.body?.string().orEmpty()
                if (resp.isSuccessful) "OK" else "${resp.code} " + text.replace("\n", " ").take(70)
            }
        } catch (e: Exception) {
            "ERR ${e.javaClass.simpleName}"
        }
    }
}
