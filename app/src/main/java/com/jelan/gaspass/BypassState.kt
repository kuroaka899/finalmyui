package com.jelan.gaspass

/**
 * Status bypass yang dibagikan antara BypassService dan MainActivity.
 * Semua akses dilakukan dari main thread.
 */
object BypassState {
    enum class Phase { IDLE, RUNNING, DONE, ERROR }

    var phase: Phase = Phase.IDLE
        private set
    var result: BypassResult? = null
        private set
    var error: String? = null
        private set

    /** true selama hasil terakhir belum ditampilkan di layar aplikasi. */
    var unseen: Boolean = false
        private set

    /** Dipasang MainActivity saat terlihat (onStart) dan dilepas di onStop. */
    var listener: (() -> Unit)? = null

    fun begin() {
        phase = Phase.RUNNING
        result = null
        error = null
        unseen = false
        listener?.invoke()
    }

    fun succeed(r: BypassResult) {
        phase = Phase.DONE
        result = r
        error = null
        unseen = true
        listener?.invoke()
    }

    fun fail(message: String) {
        phase = Phase.ERROR
        result = null
        error = message
        unseen = true
        listener?.invoke()
    }

    fun markSeen() {
        unseen = false
    }
}
