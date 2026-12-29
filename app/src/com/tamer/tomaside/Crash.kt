package com.tamer.tomaside

import android.content.Context

/**
 * أي كراش بيتكتب سطر في لوج التطبيق قبل ما النظام يقفل العملية.
 *
 * الكراش اللي مابيسيبش أثر أسوأ من أي فشل: بنكتب النوع والرسالة وأول
 * تلات أسطر من الستاك، وبعدين بنسلّم للنظام زي ما هو عشان يظهر زي العادي.
 */
object Crash {

    @Volatile private var installed = false

    fun install(ctx: Context) {
        if (installed) return
        installed = true
        val app = ctx.applicationContext
        val prev = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { t, e ->
            runCatching {
                val where = e.stackTrace.take(3).joinToString(" <- ") {
                    "${it.className.substringAfterLast('.')}.${it.methodName}:${it.lineNumber}"
                }
                TLog.line(app, "CRASH", "${t.name} | ${e.javaClass.name}: ${e.message}", where)
            }
            if (prev != null) prev.uncaughtException(t, e)
            else android.os.Process.killProcess(android.os.Process.myPid())
        }
    }
}
