package com.tamer.tomaside

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build

/**
 * الصلاحيات: بنطلبها في اللحظة اللي معناها واضح، وبنكتب القرار في اللوج.
 *
 * المايك بيتطلب وقت الرد على مكالمة — مش أول تشغيل. طلب مايك من غير سبب
 * أول ما البرنامج يفتح بيخض، ووقت الرد هو اللحظة اللي الشرح فيها بديهي.
 */
object Perm {

    const val REQ_MIC = 21
    const val REQ_NOTIF = 11

    fun hasMic(ctx: Context): Boolean =
        ctx.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

    fun hasNotifications(ctx: Context): Boolean =
        if (Build.VERSION.SDK_INT >= 33)
            ctx.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
        else true

    fun requestMic(activity: Activity) {
        activity.requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), REQ_MIC)
    }

    /** سطر واحد في اللوج لكل قرار — عشان نعرف من الجهاز نفسه إيه اللي اتسمح. */
    fun log(ctx: Context, name: String, granted: Boolean) {
        TLog.line(ctx, "SIDE", "perm", "$name | ${if (granted) "granted" else "denied"}")
    }

    fun logMic(ctx: Context) = log(ctx, "record_audio", hasMic(ctx))
    fun logNotifications(ctx: Context) = log(ctx, "notifications", hasNotifications(ctx))
}
