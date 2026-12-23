package io.github.fpqc.composecontent

/** Main-thread bookkeeping for a bounded edition. One write in flight per page. */
internal class PageWork(count: Int) {
    private val dirty = BooleanArray(count) { true }
    private val busy = BooleanArray(count)
    private val resident = BooleanArray(count)
    private var missing = count
    private var inFlight = 0
    val ready get() = missing == 0
    val idle get() = inFlight == 0

    fun current(index: Int) = resident[index] && !dirty[index] && !busy[index]

    fun invalidate(index: Int) { dirty[index] = true }

    fun begin(index: Int): Boolean {
        if (busy[index] || !dirty[index]) return false
        dirty[index] = false
        busy[index] = true
        inFlight++
        return true
    }

    /** True when newer changes arrived while the old pixels were being rendered. */
    fun finish(index: Int): Boolean {
        check(busy[index])
        busy[index] = false
        inFlight--
        if (!resident[index]) {
            resident[index] = true
            missing--
        }
        return dirty[index]
    }
}
