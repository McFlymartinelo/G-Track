package com.gtrack.track

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Lignes virtuelles d'un circuit. S3 est un split optionnel à l'intérieur du 3ᵉ secteur. */
enum class TrackLine { START_FINISH, S1, S2, S3 }

/** Nature d'un tour —maison pour exclure les tours de sortie/rentrée du meilleur tour. */
enum class LapKind { STANDING_START, FLYING_LAP, LAUNCHED, OUT_LAP, IN_LAP, INVALID }

/** Instant envoyé à [LapEngine.onTick] / [LapEngine.onCross]. */
data class TimingTick(
    val epochMs: Long,
    val elapsedMs: Long,
    val speedKmh: Float,
    val inPitLane: Boolean = false,
    val latitude: Double = 0.0,
    val longitude: Double = 0.0
)

data class LapResult(
    val number: Int,
    val startEpochMs: Long,
    val endEpochMs: Long,
    val durationMs: Long,
    val sectorMs: LongArray,
    val kind: LapKind,
    val validForBest: Boolean,
    val isSessionBest: Boolean,
    val theoreticalBestMs: Long?
)

data class LapEngineState(
    val currentLapMs: Long = 0L,
    val currentSectorMs: Long = 0L,
    val currentSectorIndex: Int = 0,
    val lapCount: Int = 0,
    val dayLapCount: Int = 0,
    val bestLapMs: Long? = null,
    val bestSectorMs: LongArray = LongArray(3) { Long.MAX_VALUE },
    val theoreticalBestMs: Long? = null,
    val deltaMs: Long = 0L,
    val sectorDeltaMs: Long = 0L,
    val laps: List<LapResult> = emptyList(),
    val lastLapKind: LapKind? = null,
    val lastSplitEpochMs: Long = 0L
)

/**
 * Moteur de chronométrage — pur Kotlin, testable sans Android.
 *
 * Sectors : 3 secteurs délimités par SF → S1 → S2 → SF. La ligne S3 est un split
 * informatif à l'intérieur du 3ᵉ secteur (cohérent avec l'[TrackManager] existant).
 *
 * Règles métier :
 *  - un tour n'est éligible au meilleur tour que s'il n'est ni out-lap ni in-lap ;
 *  - le tour optimal théorique = somme des meilleurs secteurs, **tous éligibles** ;
 *  - un out-lap commence dans la voie des stands, un in-lap s'y termine ;
 *  - un tour lancé (flying) franchit la ligne à vitesse élevée sans arrêt ;
 *  - les tours < 15 s sont rejetés (faux franchissements GNSS).
 */
class LapEngine(
    private val flyingStartSpeedKmh: Float = 60f,
    private val minLapMs: Long = 15_000L,
    initialDayLapCount: Int = 0
) {
    private val _state = MutableStateFlow(LapEngineState(dayLapCount = initialDayLapCount))
    val state: StateFlow<LapEngineState> = _state.asStateFlow()

    private var lapStartElapsedMs: Long? = null
    private var sectorStartElapsedMs: Long? = null
    private var lapStartEpochMs = 0L
    private var sectorIndex = 0
    private var currentSectors = LongArray(3)
    private var currentKind = LapKind.STANDING_START
    private var lapNumber = 0
    private var bestSectors = LongArray(3) { Long.MAX_VALUE }

    /** Remet à zéro la session en conservant le compteur de la journée. */
    fun resetSession() {
        lapStartElapsedMs = null
        sectorStartElapsedMs = null
        sectorIndex = 0
        currentSectors = LongArray(3)
        currentKind = LapKind.STANDING_START
        lapNumber = 0
        bestSectors = LongArray(3) { Long.MAX_VALUE }
        _state.value = LapEngineState(dayLapCount = _state.value.dayLapCount)
    }

    fun setDayLapCount(count: Int) {
        _state.value = _state.value.copy(dayLapCount = count)
    }

    /** Mise à jour continue des chronos affichés (à appeler à chaque fix GNSS). */
    fun onTick(tick: TimingTick) {
        val start = lapStartElapsedMs ?: return
        val sectorStart = sectorStartElapsedMs ?: return
        val lapElapsed = (tick.elapsedMs - start).coerceAtLeast(0L)
        val sectorElapsed = (tick.elapsedMs - sectorStart).coerceAtLeast(0L)

        val bestSector = bestSectors[sectorIndex.coerceIn(0, 2)]
        val sectorDelta = if (bestSector != Long.MAX_VALUE) sectorElapsed - bestSector else 0L
        val ghostAtNow = (0 until sectorIndex).sumOf { bestSectors[it].takeIf { v -> v != Long.MAX_VALUE } ?: 0L } +
            if (bestSector != Long.MAX_VALUE) minOf(sectorElapsed, bestSector) else sectorElapsed
        val bestLap = _state.value.bestLapMs
        val delta = if (bestLap != null) lapElapsed - minOf(ghostAtNow, bestLap) else 0L

        _state.value = _state.value.copy(
            currentLapMs = lapElapsed,
            currentSectorMs = sectorElapsed,
            currentSectorIndex = sectorIndex,
            deltaMs = delta,
            sectorDeltaMs = sectorDelta
        )
    }

    /**
     * Traitement d'un franchissement de ligne.
     * @return le tour finalisé lorsque [line] == [TrackLine.START_FINISH], sinon null.
     */
    fun onCross(line: TrackLine, tick: TimingTick): LapResult? = when (line) {
        TrackLine.START_FINISH -> onStartFinish(tick)
        TrackLine.S1 -> onSectorBoundary(0, tick)
        TrackLine.S2 -> onSectorBoundary(1, tick)
        TrackLine.S3 -> {
            // Split informatif : ne clôt pas le 3ᵉ secteur.
            _state.value = _state.value.copy(lastSplitEpochMs = tick.epochMs)
            null
        }
    }

    private fun onStartFinish(tick: TimingTick): LapResult? {
        val start = lapStartElapsedMs
        var finalized: LapResult? = null
        if (start != null) {
            val duration = (tick.elapsedMs - start).coerceAtLeast(0L)
            currentSectors[2] = (tick.elapsedMs - (sectorStartElapsedMs ?: tick.elapsedMs)).coerceAtLeast(0L)
            val kind = when {
                tick.inPitLane && currentKind != LapKind.OUT_LAP -> LapKind.IN_LAP
                else -> currentKind
            }
            val eligible = kind != LapKind.OUT_LAP && kind != LapKind.IN_LAP &&
                kind != LapKind.INVALID && duration >= minLapMs

            var isBest = false
            if (eligible) {
                bestSectors = bestSectors.copyOf().also { arr ->
                    currentSectors.forEachIndexed { i, t ->
                        if (t in 1 until arr[i]) arr[i] = t
                    }
                }
                val best = _state.value.bestLapMs
                isBest = best == null || duration < best
                if (isBest) _state.value = _state.value.copy(bestLapMs = duration)
            }
            val theoreticalAfter = theoreticalBestMs(bestSectors)
            finalized = LapResult(
                number = lapNumber,
                startEpochMs = lapStartEpochMs,
                endEpochMs = tick.epochMs,
                durationMs = duration,
                sectorMs = currentSectors.copyOf(),
                kind = kind,
                validForBest = eligible,
                isSessionBest = isBest,
                theoreticalBestMs = theoreticalAfter
            )
            _state.value = _state.value.copy(
                laps = (listOf(finalized) + _state.value.laps).take(20),
                lastLapKind = kind
            )
        }

        // Ouverture du tour suivant
        lapNumber++
        lapStartElapsedMs = tick.elapsedMs
        sectorStartElapsedMs = tick.elapsedMs
        lapStartEpochMs = tick.epochMs
        currentSectors = LongArray(3)
        sectorIndex = 0
        currentKind = when {
            tick.inPitLane -> LapKind.OUT_LAP
            start == null && tick.speedKmh < flyingStartSpeedKmh -> LapKind.STANDING_START
            start == null -> LapKind.LAUNCHED
            tick.speedKmh >= flyingStartSpeedKmh -> LapKind.FLYING_LAP
            else -> LapKind.LAUNCHED
        }
        _state.value = _state.value.copy(
            lapCount = lapNumber,
            dayLapCount = _state.value.dayLapCount + 1,
            currentLapMs = 0L,
            currentSectorMs = 0L,
            currentSectorIndex = 0,
            theoreticalBestMs = theoreticalBestMs(bestSectors),
            lastLapKind = currentKind
        )
        return finalized
    }

    private fun onSectorBoundary(index: Int, tick: TimingTick): LapResult? {
        if (lapStartElapsedMs == null) return null
        val elapsed = (tick.elapsedMs - (sectorStartElapsedMs ?: tick.elapsedMs)).coerceAtLeast(0L)
        currentSectors[index] = elapsed
        sectorStartElapsedMs = tick.elapsedMs
        sectorIndex = (index + 1).coerceAtMost(2)
        _state.value = _state.value.copy(
            currentSectorMs = 0L,
            currentSectorIndex = sectorIndex
        )
        return null
    }

    /** Somme des meilleurs secteurs — « tour optimal théorique ». */
    fun theoreticalBestLapMs(): Long? = theoreticalBestMs(bestSectors)

    private fun theoreticalBestMs(sectors: LongArray): Long? =
        if (sectors.all { it != Long.MAX_VALUE }) sectors.sum() else null

    companion object {
        val ELIGIBLE_KINDS = setOf(
            LapKind.STANDING_START, LapKind.FLYING_LAP, LapKind.LAUNCHED
        )
    }
}
