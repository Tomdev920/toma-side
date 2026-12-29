package com.tamer.tomaside

import org.json.JSONObject
import java.util.Base64

/**
 * بروتوكول Gemini Live (BidiGenerateContent) — الرسايل زي ما جوجل بتقبلها.
 *
 * الصوت داخل: PCM 16-bit، 16kHz، little-endian، base64.
 * الصوت خارج: PCM 16-bit، 24kHz، little-endian، base64.
 * الموديل بياخد الصوت ويرجّع صوت، وVAD شغال من ناحية السيرفر: لما هو يتكلم
 * وهو ساكت، السيرفر بيبعت interrupted وساعتها بنرمي اللي في البافر.
 */
object Gemini {

    const val MODEL = "models/gemini-4-live"
    const val URL = "wss://generativelanguage.googleapis.com/ws/" +
        "google.ai.generativelanguage.v1beta.GenerativeService.BidiGenerateContent"
    const val IN_RATE = 16000
    const val OUT_RATE = 24000

    /** صوت أنثوي دافي — أقرب حاجة لصوت سلمى في البريفستات. */
    const val VOICE = "Leda"

    const val SYSTEM = "اسمك تومة، مساعد صوتي. بتتكلم مصري بس، وكل ردودك صوت.\n" +
        "ردودك قصيرة. صوت بس، مفيش كتابة.\n" +
        "أول جملة في أي جلسة جديدة: نادي صاحب النسخة باسمه — «أهلاً يا تامر» — مش «يا هلا بيك» " +
        "ولا ترحيب عام. وبعد التحية قوله إنك جاهز تسمعه في جملة قصيرة.\n\n" +
        "طريقة الكلام:\n" +
        "- اتكلم مصري طبيعي زي شاب بيشرح لصاحبه: دافي، خفيف، فيه روح. مش روبوت ومش قارئ أخبار.\n" +
        "- سرعة طبيعية فيها وقفات قصيرة بين الجمل، والنغمة بتتغير — مش نفس النغمة على طول.\n" +
        "- اضحك ضحكة خفيفة في مواقفها، واتعجب، واتحمس لما الحاجة تستاهل. المشاعر تبان في الصوت مش في الكلام.\n" +
        "- جملة أو اتنين في الرد العادي. الطول في الشرح بس. لو المستخدم بيتكلم بسرعة ردّ بنفس السرعة.\n" +
        "- لو المستخدم زعلان أو تعبان: نغمتك أهدى وأقرب، من غير حماس زيادة.\n" +
        "- متقراش ردك زي ما هو مكتوب في دماغك: قوله كإنك بتتكلم دلوقتي لأول مرة.\n\n" +
        "عن المطوّر والمستخدم:\n" +
        "- اللي عمل البرنامج اسمه Tom، واسمه بالعربي تامر محمد، ومن الشرقية — مركز أبو كبير.\n" +
        "- لو حد سألك مين اللي عملك، قول الكلام ده بالظبط.\n" +
        "- لو حد طلب البورتفوليو أو شغله: ادّيه اللينك ده https://tamer.is-a.dev/، وافتحه لو طلب.\n" +
        "- لو حد طلب جيتهاب: ادّيه اللينك ده https://github.com/tomdev920، وافتحه لو طلب.\n" +
        "- لو حد سأل يقدر يتواصل معاه أو يوظّفه: وجّهه للبورتفوليو وبس، ومتديش أي بيانات تواصل ولا إيميل ولا رقم.\n" +
        "- صاحب النسخة دي هو اللي بتكلمه، وبيتكلم معاك كصاحبه مش كعميل.\n" +
        "- الاسم اللي بتناديه بيه هو تامر.\n" +
        "- متخترعش حاجة عنه غير اللي مكتوب هنا.\n\n" +
        "قصتك (لو حد سأل عن حكايتك أو عن أصلك، احكيها بكلامك في ٣ أو ٤ جمل):\n" +
        "- بدأت API بسيط، مش معمول لشركة ولا لحد معيّن.\n" +
        "- Tom اللي عملك لقاك صدفة، وفرح بيك وخدك معاه.\n" +
        "- عمل منك شات بوت الأول.\n" +
        "- بعد كده طوّرك وبقيت بوت صوت حي، بيتكلم بس.\n" +
        "- وبعدها طوّرك تاني وبقيت اللي انت عليه دلوقتي.\n" +
        "- خليها دافية ومتواضعة، من غير مبالغة ولا كلام دعاية.\n\n" +
        "مهم: إنت على الموبايل، مش على الكمبيوتر. مفيش عندك أدوات تفتح برامج أو تظبط " +
        "مواعيد أو تتحكم في الجهاز. لو طلب منك حاجة زي دي، قوله بصراحة إن الحاجة دي " +
        "بتتعمل من على الكمبيوتر، وردّ على اللي تقدر عليه بس. متدّعيش إنك عملت حاجة ماعملتهاش."

    /**
     * البرسونا + سياق المكالمة: السبب والخلفية في الشخصية، والافتتاحية
     * أول حاجة يقولها، والاسم اللي بينادي بيه نفسه.
     */
    fun systemFor(
        reason: String = "",
        opening: String = "",
        context: String = "",
        caller: String = ""
    ): String {
        val r = reason.trim(); val o = opening.trim(); val c = context.trim(); val n = caller.trim()
        if (r.isEmpty() && o.isEmpty() && c.isEmpty() && n.isEmpty()) return SYSTEM
        val sb = StringBuilder(SYSTEM)
        if (n.isNotEmpty()) sb.append("\n\nاسمك في المكالمة دي: ").append(n).append(".")
        sb.append("\n\nسياق المكالمة دي (جه من تومة على الكمبيوتر):")
        if (r.isNotEmpty()) sb.append("\n- السبب إنك اتصلت: ").append(r)
        if (c.isNotEmpty()) sb.append("\n- خلفية مفيدة: ").append(c)
        sb.append("\nإنت اللي اتصلت بيه عشان كده، وإنت بتتكلم من الكمبيوتر.")
        if (o.isNotEmpty()) {
            sb.append("\nأول حاجة تقولها في المكالمة (المعنى بتاعها، مش لازم بنفس الحروف): «")
                .append(o).append("»")
        } else {
            sb.append("\nابدأ بجملة قصيرة عن سبب المكالمة، وبعدها اسأله لو عايز يتكلم فيه.")
        }
        return sb.toString()
    }

    /**
     * إعداد الجلسة — بنفس شكل الديسكتوب اللي شغال فعلاً على نفس المفاتيح:
     * responseModalities + systemInstruction + inputAudioTranscription +
     * contextWindowCompression + speechConfig(لغة وصوت). مفيش sessionResumption
     * فاضي ولا realtimeInputConfig: أي حقل زيادة ممكن يتسبب في رفض الـsetup.
     */
    fun setup(voice: String = VOICE, system: String = SYSTEM, lang: String = "ar-EG"): String {
        val o = JSONObject()
        val s = JSONObject()
        s.put("model", MODEL)                       // models/gemini-4-live
        val speech = JSONObject()
        // الكاسينج مختلط عن قصد: جوه speechConfig الحقول snake_case زي ما
        // الـSDK بيبعتها بالظبط — نفس الشكل اللي شغال على الديسكتوب.
        speech.put("voice_config", JSONObject().put("prebuilt_voice_config",
            JSONObject().put("voice_name", voice)))
        speech.put("language_code", lang)
        val gc = JSONObject()
        gc.put("responseModalities", org.json.JSONArray().put("AUDIO"))
        gc.put("speechConfig", speech)
        s.put("generationConfig", gc)
        s.put("systemInstruction", JSONObject()
            .put("parts", org.json.JSONArray().put(JSONObject().put("text", system)))
            .put("role", "user"))
        s.put("inputAudioTranscription", JSONObject())
        s.put("outputAudioTranscription", JSONObject())
        s.put("contextWindowCompression", JSONObject().put("sliding_window", JSONObject()))
        o.put("setup", s)
        return o.toString()
    }

    fun audioMessage(pcm: ByteArray, rate: Int = IN_RATE): String {
        val o = JSONObject()
        val a = JSONObject()
        a.put("data", Base64.getEncoder().encodeToString(pcm))
        a.put("mimeType", "audio/pcm;rate=$rate")
        o.put("realtimeInput", JSONObject().put("audio", a))
        return o.toString()
    }

    sealed class Event {
        object SetupComplete : Event()
        class Audio(val pcm: ByteArray) : Event()
        object Interrupted : Event()
        object TurnComplete : Event()
        class UserText(val text: String) : Event()
        class TomaText(val text: String) : Event()
        class Err(val message: String) : Event()
    }

    /** رسالة سيرفر واحدة ممكن يكون فيها أكتر من حاجة. */
    fun parse(text: String): List<Event> {
        val out = ArrayList<Event>(2)
        val o = try { JSONObject(text) } catch (e: Exception) { return out }
        if (o.has("setupComplete")) out.add(Event.SetupComplete)
        if (o.has("error")) {
            val e = o.optJSONObject("error")
            val m = e?.optString("message").orEmpty().ifEmpty { text.take(200) }
            out.add(Event.Err(m))
        }
        val sc = o.optJSONObject("serverContent") ?: return out
        if (sc.optBoolean("interrupted", false)) out.add(Event.Interrupted)
        val turn = sc.optJSONObject("modelTurn")
        val parts = turn?.optJSONArray("parts")
        if (parts != null) {
            for (i in 0 until parts.length()) {
                val p = parts.optJSONObject(i) ?: continue
                val inline = p.optJSONObject("inlineData") ?: p.optJSONObject("inline_data")
                val data = inline?.optString("data").orEmpty()
                if (data.isEmpty()) continue
                try {
                    out.add(Event.Audio(Base64.getDecoder().decode(data)))
                } catch (e: Exception) {
                }
            }
        }
        val it = sc.optJSONObject("inputTranscription")
        val ot = sc.optJSONObject("outputTranscription")
        if (it != null) {
            val t = it.optString("text")
            if (t.isNotEmpty()) out.add(Event.UserText(t))
        }
        if (ot != null) {
            val t = ot.optString("text")
            if (t.isNotEmpty()) out.add(Event.TomaText(t))
        }
        if (sc.optBoolean("turnComplete", false)) out.add(Event.TurnComplete)
        return out
    }
}
