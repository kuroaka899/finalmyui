package com.jelan.gaspass

import java.time.LocalDateTime

/**
 * Jendela akses MuuiShortlinks berdasarkan waktu lokal perangkat.
 * Batas akhir bersifat eksklusif: akses berlaku sampai akhir 24 Desember 2026.
 */
object AccessWindow {
    const val UPDATE_CHANNEL = "https://whatsapp.com/channel/0029VbEguFb59PwJ1Sk3Xf0b"

    // Akses aktif mulai 11 Desember 2026 dan expired setelah 24 Desember 2026 berakhir (jam perangkat).
    private val startsAt = LocalDateTime.of(2026, 12, 11, 0, 0)
    private val expiresAt = LocalDateTime.of(2026, 12, 25, 0, 0)

    enum class State { NOT_STARTED, ACTIVE, EXPIRED }

    fun currentState(now: LocalDateTime = LocalDateTime.now()): State = when {
        now.isBefore(startsAt) -> State.NOT_STARTED
        !now.isBefore(expiresAt) -> State.EXPIRED
        else -> State.ACTIVE
    }
}
