package com.tamer.tomaside

import android.content.Context
import android.widget.ImageView

/**
 * الشخصية — نسخة ثابتة آمنة.
 *
 * الأنيميشن (WebP متحرك) اتشال مؤقتًا: أندرويد بيفك كل فريم ويحتفظ بيه،
 * و١١١ فريم 320×320 RGBA = حوالي ٤٥ ميجا في الرام، وده اللي كان بيجمّد
 * التطبيق على موبايله. لحد ما نشوف مسار فيديو شفاف بخفة حقيقية، دي صورة
 * واحدة بشفافية حقيقية، تكلفتها ثابتة وصغيرة.
 */
object Character {

    fun bind(ctx: Context, view: ImageView, resId: Int, loop: Boolean = true) {
        // مفيش فك أنيميشن: صورة واحدة بنفس الشفافية
        view.setImageResource(R.drawable.char_still)
    }

    fun start(d: android.graphics.drawable.Drawable?) {}
    fun stop(d: android.graphics.drawable.Drawable?) {}
}
