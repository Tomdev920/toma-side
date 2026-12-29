package com.tamer.tomaside.transport

import java.util.ArrayDeque

/**
 * بافر التشغيل: بنستقبل أسرع من التشغيل بشوية، والبافر بيمتص ده.
 *
 * - أقل من العمق المستهدف = underrun (سكوت) وبيتحسب.
 * - أكتر من السقف = بنرمي الأقدم (drop-oldest)، عشان نتأخرش على الصوت الحقيقي.
 *   التأخير في مكالمة أسوأ من فريم ناقص.
 */
class JitterBuffer(
    private val frameMs: Int = 20,
    private val targetMs: Int = 150,
    private val maxMs: Int = 240
) {
    private val queue = ArrayDeque<ByteArray>()
    private val lock = Any()

    /**
     * العمق المستهدف بيتحرك لفوق لو الشبكة بتوصل متأخرة، وبينزلش تاني
     * (التذبذب أسوأ من تأخير ثابت). السقف هو maxMs.
     */
    private var target = targetMs

    var dropped = 0
        private set
    var underruns = 0
        private set
    var maxDepth = 0
        private set
    var received = 0
        private set

    val targetFrames: Int get() = target / frameMs
    val targetNowMs: Int get() = target
    var raised = 0
        private set

    fun push(payload: ByteArray) {
        synchronized(lock) {
            received += 1
            queue.addLast(payload)
            val cap = maxMs / frameMs
            while (queue.size > cap) {
                queue.removeFirst()
                dropped += 1
            }
            if (queue.size > maxDepth) maxDepth = queue.size
            // البافر أعمق من المستهدف بثلاث فريمات؟ يبقى الصوت بيوصل متأخر:
            // نرفع المستهدف فريم فريم لحد السقف بدل ما نحسبها underruns.
            if (queue.size * frameMs > target + frameMs * 3 && target < maxMs) {
                target = (target + frameMs).coerceAtMost(maxMs)
                raised += 1
            }
        }
    }

    /** (الفريم أو null لو البافر فاضي) — العدّ بيتعمل بـnoteUnderrun. */
    fun pop(): ByteArray? = synchronized(lock) {
        if (queue.isEmpty()) null else queue.removeFirst()
    }

    fun noteUnderrun() = synchronized(lock) { underruns += 1 }

    fun depth(): Int = synchronized(lock) { queue.size }

    fun clear() = synchronized(lock) { queue.clear() }

    /** مكالمة جديدة = أرقام من الأول: العدادات بتتصفّر مع البافر. */
    fun reset() = synchronized(lock) {
        queue.clear()
        dropped = 0
        underruns = 0
        maxDepth = 0
        received = 0
        raised = 0
        target = targetMs
    }
}
