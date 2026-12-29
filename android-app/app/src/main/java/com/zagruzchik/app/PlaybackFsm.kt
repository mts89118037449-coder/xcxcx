package com.zagruzchik.app

/**
 * Явный конечный автомат состояний воспроизведения (чистая Kotlin-логика без Android API).
 * Защищает плеер от гонок поколений очереди (`queueGen`), бесконечных циклов ошибок
 * и ложного переигрывания последнего трека после завершения конечного плейлиста.
 */
internal object PlaybackFsm {

    enum class Phase {
        IDLE,
        COALESCING_SKIP,
        RESOLVING,
        BUFFERING,
        PLAYING,
        PAUSED,
        RECOVERING,
        ENDED,
        ERROR,
    }

    data class Snapshot(
        val phase: Phase = Phase.IDLE,
        val gen: Int = 0,
        val trackKey: String? = null,
        val targetIndex: Int? = null,
        val autoSkips: Int = 0,
        val recoveryAttempt: Int = 0,
        val errorMessage: String? = null,
    )

    enum class EndAction {
        STOP_AT_PLAYLIST_END,
        SEEK_NEXT_READY,
        REFILL_QUEUE,
        ADVANCE_UNPREPARED,
    }

    /** Возвращает true, если событие относится к устаревшему поколению очереди и должно быть отброшено. */
    fun isStale(state: Snapshot, eventGen: Int): Boolean = eventGen != state.gen

    /** Начало новой очереди (или нового выбранного трека в очереди). */
    fun onNewQueue(gen: Int, trackKey: String?, ready: Boolean): Snapshot = Snapshot(
        phase = if (ready) Phase.BUFFERING else Phase.RESOLVING,
        gen = gen,
        trackKey = trackKey,
        targetIndex = null,
        autoSkips = 0,
        recoveryAttempt = 0,
        errorMessage = null,
    )

    /** Поставлен отложенный/склеенный скип при быстром протапе. */
    fun onSkipQueued(state: Snapshot, targetIndex: Int, trackKey: String?): Snapshot = state.copy(
        phase = Phase.COALESCING_SKIP,
        trackKey = trackKey,
        targetIndex = targetIndex,
        errorMessage = null,
    )

    /** Поток успешно найден — переходим к буферизации и старту Media3. */
    fun onResolved(state: Snapshot, eventGen: Int, trackKey: String?): Snapshot {
        if (isStale(state, eventGen)) return state
        return state.copy(
            phase = Phase.BUFFERING,
            trackKey = trackKey ?: state.trackKey,
            targetIndex = null,
            errorMessage = null,
        )
    }

    /** Звук реально пошёл — сбрасываем счётчики автоскипов и восстановления. */
    fun onPlaying(state: Snapshot, eventGen: Int, trackKey: String?): Snapshot {
        if (isStale(state, eventGen)) return state
        return state.copy(
            phase = Phase.PLAYING,
            trackKey = trackKey ?: state.trackKey,
            targetIndex = null,
            autoSkips = 0,
            recoveryAttempt = 0,
            errorMessage = null,
        )
    }

    /** Пауза (пользовательская или по аудиофокусу). */
    fun onPaused(state: Snapshot, eventGen: Int): Snapshot {
        if (isStale(state, eventGen)) return state
        return state.copy(phase = Phase.PAUSED)
    }

    /** Запущена попытка восстановления потока после ошибки или зависшей буферизации. */
    fun onRecoveryStarted(state: Snapshot, eventGen: Int, attempt: Int): Snapshot {
        if (isStale(state, eventGen)) return state
        return state.copy(phase = Phase.RECOVERING, recoveryAttempt = attempt)
    }

    /** Завершение очереди: фиксирует фазу ENDED без запуска сторожа. */
    fun onEnded(state: Snapshot, eventGen: Int): Snapshot {
        if (isStale(state, eventGen)) return state
        return state.copy(phase = Phase.ENDED, targetIndex = null, errorMessage = null)
    }

    /**
     * Сбой текущего трека: возвращает новое состояние и флаг, нужно ли автоматически
     * переключаться на следующий трек (`true`) или остановиться с ошибкой (`false`).
     */
    fun onFailure(
        state: Snapshot,
        eventGen: Int,
        maxAutoSkips: Int,
        hasMoreOrInfinite: Boolean,
        reason: String,
    ): Pair<Snapshot, Boolean> {
        if (isStale(state, eventGen)) return state to false
        if (state.autoSkips >= maxAutoSkips || !hasMoreOrInfinite) {
            return state.copy(
                phase = Phase.ERROR,
                targetIndex = null,
                errorMessage = reason,
            ) to false
        }
        return state.copy(
            phase = Phase.RESOLVING,
            autoSkips = state.autoSkips + 1,
            targetIndex = null,
            errorMessage = reason,
        ) to true
    }

    /**
     * Решение при достижении `Player.STATE_ENDED`:
     * - на конечном плейлисте честно останавливаемся (не переигрываем последний трек сторожем);
     * - при готовом следующем MediaItem — переходим на него;
     * - при неподготовленном хвосте очереди — доподготавливаем;
     * - в бесконечной Ауре/радио — запрашиваем новую волну.
     */
    fun decideOnEnded(
        manualPause: Boolean,
        casting: Boolean,
        skipPending: Boolean,
        hasNextMediaItem: Boolean,
        hasUnpreparedInQueue: Boolean,
        canExtendInfinite: Boolean,
    ): EndAction = when {
        manualPause || casting || skipPending -> EndAction.STOP_AT_PLAYLIST_END
        hasNextMediaItem -> EndAction.SEEK_NEXT_READY
        hasUnpreparedInQueue -> EndAction.ADVANCE_UNPREPARED
        canExtendInfinite -> EndAction.REFILL_QUEUE
        else -> EndAction.STOP_AT_PLAYLIST_END
    }
}
