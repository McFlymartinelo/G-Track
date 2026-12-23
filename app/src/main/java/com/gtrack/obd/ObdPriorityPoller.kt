package com.gtrack.obd

import android.os.SystemClock
import com.gtrack.diagnostic.DiagnosticLog
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout
import kotlin.math.max

/** État de fraîcheur d'une métrique, calculé par [ObdPriorityPoller]. */
enum class MetricStatus { NEVER, FRESH, STALE, UNSUPPORTED }

/** Configuration de la boucle (valeurs par défaut calibrées pour l'Android Auto). */
data class ObdPollConfig(
    /** Période minimale d'un cycle. Les commandes ELM327 prennent ~30-80 ms chacune. */
    val cyclePeriodMs: Long = 1_000L,
    /** Timeout par commande (évite qu'un PID muet bloque la boucle). */
    val commandTimeoutMs: Long = 1_000L,
    /** Première requête : l'ELM327 cherche le protocole CAN (« SEARCHING… »), c'est plus long. */
    val startupTimeoutMs: Long = 5_000L,
    /** Échecs consécutifs avant de blacklister un PID pour la session. */
    val unsupportedThreshold: Int = 4,
    /** Âge minimal d'une valeur « ancienne » ; allongé pour les tiers lus moins souvent. */
    val staleAfterMs: Long = 3_000L,
    /** 0 = jamais de retry ; ex. 60 pour retenter les PIDs blacklistés chaque minute. */
    val retryDisabledEveryCycles: Int = 60,
    /** Taille du buffer d'échantillons pour l'enregistrement (DROP_OLDEST). */
    val sampleBufferSize: Int = 512
)

/** Instantané publié à l'UI (version « snapshot + âge »). */
data class ObdPollSnapshot(
    val values: ObdSnapshot = ObdSnapshot(),
    /** Âge en ms de chaque clé au moment de la publication. */
    val ageMs: Map<String, Long> = emptyMap(),
    val status: Map<String, MetricStatus> = emptyMap(),
    val cycleIndex: Int = 0,
    val lastCycleAtEpochMs: Long = 0L,
    val lastCycleDurationMs: Long = 0L,
    val attempted: Int = 0,
    val matched: Int = 0,
    val disabledCount: Int = 0,
    val headerSwitchCount: Int = 0,
    val lastHeader: String? = null
) {
    fun statusOf(metricKey: String): MetricStatus = status[metricKey] ?: MetricStatus.NEVER
    fun ageOf(metricKey: String): Long? = ageMs[metricKey]
}

/**
 * Un échantillon brut, émis pour chaque réponse ELM327 — c'est cette flux qui
 * alimente l'enregistrement (epoch_ms + elapsed_ms + commande + réponse)
 * et le recalage vidéo. L'UI, elle, ne consomme que [snapshot] (découplée).
 */
data class ObdPollSample(
    val epochMs: Long,
    val elapsedMs: Long,
    val cycleIndex: Int,
    val tier: ObdPollTier,
    val header: String,
    val command: String,
    val metricKey: String?,
    val rawResponse: String?,
    val ok: Boolean,
    val values: ObdSnapshot
)

/**
 * Boucle d'interrogation OBD2 priorisée et résiliente.
 *
 * Responsabilités :
 *  1. ONCE au démarrage, FAST chaque cycle, MEDIUM/3 cycles, SLOW/10 cycles ;
 *  2. regroupement par header CAN pour minimiser les `ATSH` ;
 *  3. filtrage sur les métriques réellement actives (widgets + profil de logging) ;
 *  4. timeouts/erreurs isolés : une valeur valide n'est jamais écrasée par un échec ;
 *  5. publication d'un snapshot « fraîcheur » pour l'UI et d'un flux brut pour le log.
 */
class ObdPriorityPoller(
    private val connector: ObdConnector,
    private val scope: CoroutineScope,
    private val config: ObdPollConfig = ObdPollConfig()
) {
    private val _snapshot = MutableStateFlow(ObdPollSnapshot())
    val snapshot: StateFlow<ObdPollSnapshot> = _snapshot.asStateFlow()

    private val _samples = MutableSharedFlow<ObdPollSample>(
        extraBufferCapacity = config.sampleBufferSize,
        onBufferOverflow = BufferOverflow.DROP_OLDEST
    )
    val samples: Flow<ObdPollSample> = _samples.asSharedFlow()

    @Volatile private var running = false
    private var job: Job? = null

    private var activeMetrics: Set<String> = emptySet()
    private var loggingProfile: Set<String> = emptySet()

    private val disabledPids = HashSet<String>()
    private val failureStreak = HashMap<String, Int>()
    private val lastSuccessMs = HashMap<String, Long>()
    /** Idem par clé métrique (« speed », « oil_temp »…), celle que lisent les écrans. */
    private val metricLastSuccessMs = HashMap<String, Long>()
    private var lastCycleDurationMs = 0L

    private var currentHeader: String? = null
    private var headerSwitchCount = 0
    private var sessionStartElapsedMs = 0L
    private var firstCycleDone = false

    /** Appelé à chaque changement de configuration (pages widgets / profil de logging). */
    fun configure(widgetMetrics: Set<String>, loggingMetrics: Set<String> = emptySet()) {
        activeMetrics = widgetMetrics.toSet()
        loggingProfile = loggingMetrics.toSet()
    }

    /** Réinitialise l'état de session : valeurs, blacklist, header et horloge elapsed. */
    fun startSession() {
        sessionStartElapsedMs = SystemClock.elapsedRealtime()
        firstCycleDone = false
        disabledPids.clear()
        failureStreak.clear()
        lastSuccessMs.clear()
        metricLastSuccessMs.clear()
        lastCycleDurationMs = 0L
        currentHeader = null
        headerSwitchCount = 0
        _snapshot.value = ObdPollSnapshot()
    }

    fun start() {
        if (running) return
        running = true
        currentHeader = null // un scan a pu changer le header entre-temps
        if (sessionStartElapsedMs == 0L) startSession()
        job = scope.launch {
            var cycle = 1
            while (running && isActive) {
                if (!connector.isReady) {
                    currentHeader = null // l'initialisation ELM327 (ATZ) efface le header
                    delay(200)
                    continue
                }
                val t0 = SystemClock.elapsedRealtime()
                runCycle(cycle, firstCycle = !firstCycleDone)
                firstCycleDone = true
                val duration = SystemClock.elapsedRealtime() - t0
                lastCycleDurationMs = duration
                _snapshot.value = _snapshot.value.copy(lastCycleDurationMs = duration)
                delay(max(0L, config.cyclePeriodMs - duration))
                cycle++
            }
        }
    }

    fun stop() {
        running = false
        job?.cancel()
        job = null
    }

    fun isRunning(): Boolean = running

    /** Force une nouvelle tentative sur les PIDs blacklistés (bouton « Retest PID »). */
    fun clearDisabledPids() {
        disabledPids.clear()
        failureStreak.clear()
    }

    // -------------------------------------------------------------------------
    // Cycle
    // -------------------------------------------------------------------------

    private suspend fun runCycle(cycle: Int, firstCycle: Boolean) {
        val metrics = activeMetrics + loggingProfile
        val tiers = buildSet {
            add(ObdPollTier.FAST)
            ObdPollTier.MEDIUM.takeIf { it.isDue(cycle, firstCycle) }?.let { add(it) }
            ObdPollTier.SLOW.takeIf { it.isDue(cycle, firstCycle) }?.let { add(it) }
        }
        val retryRound = config.retryDisabledEveryCycles > 0 &&
            cycle % config.retryDisabledEveryCycles == 0

        val queries = ObdAlpinePidCatalog.queriesFor(
            activeMetrics = metrics,
            tiers = tiers
        ) + if (firstCycle) ObdAlpinePidCatalog.startupQueries() else emptyList()

        var values = _snapshot.value.values
        var attempted = 0
        var matched = 0

        cycle@ for ((header, group) in groupByHeader(queries, retryRound)) {
            // Sans le bon header, la réponse viendrait d'un autre calculateur.
            if (!applyHeaderIfNeeded(header)) continue
            for (query in group) {
                val key = query.statusKey()
                if (key in disabledPids && !retryRound) continue

                attempted++
                val command = query.modeAndPid?.uppercase()
                    ?: "01${query.pidHex.uppercase()}"
                val timeoutMs = if (query.tier == ObdPollTier.ONCE) {
                    config.startupTimeoutMs
                } else {
                    config.commandTimeoutMs
                }
                val response = safeSend(command, timeoutMs)
                // Liaison perdue : ce n'est pas le PID qui est en cause.
                if (response == null && !connector.isReady) break@cycle
                val bytes = response?.let { parseBytes(query, it) }

                if (bytes != null && bytes.isNotEmpty()) {
                    matched++
                    failureStreak.remove(key)
                    disabledPids.remove(key)
                    values = applyParsed(values, query, bytes)
                    val now = System.currentTimeMillis()
                    lastSuccessMs[key] = now
                    query.metricKey?.let { metricLastSuccessMs[it] = now }
                } else {
                    registerFailure(query, key)
                }

                DiagnosticLog.recordPid(header, command, response, ok = bytes != null && bytes.isNotEmpty())
                _samples.tryEmit(
                    ObdPollSample(
                        epochMs = System.currentTimeMillis(),
                        elapsedMs = SystemClock.elapsedRealtime() - sessionStartElapsedMs,
                        cycleIndex = cycle,
                        tier = query.tier,
                        header = header,
                        command = command,
                        metricKey = query.metricKey,
                        rawResponse = response,
                        ok = bytes != null && bytes.isNotEmpty(),
                        values = values
                    )
                )
            }
        }

        publish(values, cycle, attempted, matched)
    }

    private fun registerFailure(query: ObdPidQuery, key: String) {
        val streak = (failureStreak[key] ?: 0) + 1
        failureStreak[key] = streak
        if (streak >= config.unsupportedThreshold && disabledPids.add(key)) {
            ObdDebugLog.logInfo(
                "PID $key (${query.modeAndPid ?: query.pidHex}) non supporté — désactivé pour cette session"
            )
        }
    }

    private fun publish(values: ObdSnapshot, cycle: Int, attempted: Int, matched: Int) {
        val now = System.currentTimeMillis()
        val age = HashMap<String, Long>()
        val status = HashMap<String, MetricStatus>()
        val byMetric = ObdAlpinePidCatalog.prioritizedQueries()
            .filter { it.metricKey != null }
            .groupBy { it.metricKey!! }
        for (key in activeMetrics + loggingProfile) {
            val queries = byMetric[key].orEmpty()
            val last = metricLastSuccessMs[key]
            val elapsed = last?.let { now - it }
            age[key] = elapsed ?: Long.MAX_VALUE
            status[key] = when {
                queries.isNotEmpty() && queries.all { it.statusKey() in disabledPids } ->
                    MetricStatus.UNSUPPORTED
                elapsed == null -> MetricStatus.NEVER
                elapsed > staleAfterMs(queries) -> MetricStatus.STALE
                else -> MetricStatus.FRESH
            }
        }
        _snapshot.value = ObdPollSnapshot(
            values = values,
            ageMs = age,
            status = status,
            cycleIndex = cycle,
            lastCycleAtEpochMs = now,
            lastCycleDurationMs = 0L,
            attempted = attempted,
            matched = matched,
            disabledCount = disabledPids.size,
            headerSwitchCount = headerSwitchCount,
            lastHeader = currentHeader
        )
    }

    /** Une valeur n'est « ancienne » qu'après deux lectures prévues et manquées. */
    private fun staleAfterMs(queries: List<ObdPidQuery>): Long {
        val everyNCycles = queries.minOfOrNull { it.tier.everyNCycles } ?: 1
        val cycleMs = max(config.cyclePeriodMs, lastCycleDurationMs)
        return max(config.staleAfterMs, 2L * everyNCycles * cycleMs)
    }

    // -------------------------------------------------------------------------
    // Header CAN — regroupement et ATSH
    // -------------------------------------------------------------------------

    private fun groupByHeader(
        queries: List<ObdPidQuery>,
        retryRound: Boolean
    ): List<Pair<String, List<ObdPidQuery>>> {
        val headerPriority = listOf(ObdAlpinePidCatalog.DEFAULT_HEADER, "7E1", "740", "745")
        val groups = queries.groupBy { ObdAlpinePidCatalog.effectiveHeader(it) }
            .map { (header, list) -> header to list }
        return groups
            .sortedWith(
                compareBy<Pair<String, List<ObdPidQuery>>> { (header, _) ->
                    val p = headerPriority.indexOf(header).let { if (it < 0) 99 else it }
                    // Conserver le header courant en tête évite un ATSH supplémentaire.
                    if (header == currentHeader) -1 else p
                }.thenByDescending { (_, list) -> list.count { q -> q.tier == ObdPollTier.FAST } }
            )
            .map { (header, list) ->
                val ordered = list
                    .filter { !it.statusKey().let { k -> k in disabledPids && !retryRound } }
                    .sortedWith(compareBy { ObdPollTier.EXECUTION_ORDER.indexOf(it.tier) })
                header to ordered
            }
            .filter { it.second.isNotEmpty() }
    }

    private suspend fun applyHeaderIfNeeded(header: String): Boolean {
        if (header == currentHeader) return true
        if (safeSend("ATSH$header")?.contains("OK", ignoreCase = true) != true) {
            currentHeader = null
            return false
        }
        // Par défaut l'ELM327 n'écoute que 7E8-7EF : les réponses des pneus (765) ou de la
        // direction (760) seraient ignorées. Un clone qui refuse ATCRA répond « ? », sans effet.
        ObdAlpinePidCatalog.responseAddress(header)?.let { safeSend("ATCRA$it") }
        currentHeader = header
        headerSwitchCount++
        return true
    }

    // -------------------------------------------------------------------------
    // Transport, parsing, écriture du snapshot
    // -------------------------------------------------------------------------

    private suspend fun safeSend(
        command: String,
        timeoutMs: Long = config.commandTimeoutMs
    ): String? = try {
        withTimeout(timeoutMs) { connector.sendCommand(command) }
    } catch (_: Exception) {
        null
    }

    private fun parseBytes(query: ObdPidQuery, response: String): IntArray? =
        if (query.modeAndPid != null) {
            ObdExtendedPid.parseBytes(response, query.modeAndPid)
        } else {
            ObdPid.parseMode01Bytes(response, query.pidHex.uppercase())
        }

    private fun applyParsed(
        current: ObdSnapshot,
        query: ObdPidQuery,
        bytes: IntArray
    ): ObdSnapshot {
        val decoder = query.decoder
        val writer = query.writer
        if (decoder != null) {
            val value = decoder(bytes) ?: return current
            return if (writer != null) writer(current, value) else applyDecoded(current, query.field, value)
        }
        return applyNative(current, query.field, bytes)
    }

    private fun applyDecoded(
        current: ObdSnapshot,
        field: ObdTelemetryField,
        value: Float
    ): ObdSnapshot = when (field) {
        ObdTelemetryField.SPEED -> current.copy(speedKmh = value)
        ObdTelemetryField.RPM -> current.copy(rpm = value.toInt())
        ObdTelemetryField.COOLANT -> current.copy(waterTempC = value)
        ObdTelemetryField.OIL_TEMP -> current.copy(oilTempC = value)
        ObdTelemetryField.INTAKE_MAP -> {
            val map = value.toInt()
            current.copy(mapKpa = map, turboPressureBar = ObdPid.turboBar(map, current.baroKpa))
        }
        ObdTelemetryField.BAROMETRIC -> {
            val baro = value.toInt()
            current.copy(baroKpa = baro, turboPressureBar = ObdPid.turboBar(current.mapKpa, baro))
        }
        ObdTelemetryField.TIMING_ADVANCE -> current.copy(ignitionAdvanceBtdc = value)
        ObdTelemetryField.ENGINE_LOAD -> current.copy(engineLoadPercent = value)
        ObdTelemetryField.THROTTLE -> current.copy(throttlePercent = value)
        ObdTelemetryField.O2_VOLTAGE -> current.copy(o2VoltageV = value)
        ObdTelemetryField.AFR_LAMBDA, ObdTelemetryField.AFR_EQUIV -> current.copy(afr = value)
        ObdTelemetryField.EXTENDED -> current
    }

    private fun applyNative(
        current: ObdSnapshot,
        field: ObdTelemetryField,
        bytes: IntArray
    ): ObdSnapshot = when (field) {
        ObdTelemetryField.SPEED -> current.copy(speedKmh = ObdPid.speedKmh(bytes))
        ObdTelemetryField.RPM -> current.copy(rpm = ObdPid.rpm(bytes))
        ObdTelemetryField.COOLANT -> current.copy(waterTempC = ObdPid.coolantC(bytes))
        ObdTelemetryField.OIL_TEMP -> current.copy(oilTempC = ObdPid.oilTempC(bytes))
        ObdTelemetryField.INTAKE_MAP -> {
            val map = ObdPid.mapKpa(bytes)
            current.copy(mapKpa = map, turboPressureBar = ObdPid.turboBar(map, current.baroKpa))
        }
        ObdTelemetryField.BAROMETRIC -> {
            val baro = ObdPid.mapKpa(bytes)
            current.copy(baroKpa = baro, turboPressureBar = ObdPid.turboBar(current.mapKpa, baro))
        }
        ObdTelemetryField.TIMING_ADVANCE -> current.copy(ignitionAdvanceBtdc = ObdPid.timingAdvanceBtdc(bytes))
        ObdTelemetryField.ENGINE_LOAD -> current.copy(engineLoadPercent = ObdPid.engineLoadPercent(bytes))
        ObdTelemetryField.THROTTLE -> current.copy(throttlePercent = ObdPid.throttlePercent(bytes))
        ObdTelemetryField.O2_VOLTAGE -> current.copy(o2VoltageV = ObdPid.o2VoltageV(bytes))
        ObdTelemetryField.AFR_LAMBDA -> current.copy(afr = ObdPid.afrFromLambda(bytes) ?: current.afr)
        ObdTelemetryField.AFR_EQUIV -> current.copy(afr = ObdPid.afrFromCommandedEquiv(bytes) ?: current.afr)
        ObdTelemetryField.EXTENDED -> current
    }
}
