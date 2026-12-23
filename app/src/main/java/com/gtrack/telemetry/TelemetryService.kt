package com.gtrack.telemetry

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.bluetooth.BluetoothAdapter
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.location.Location
import android.os.Build
import android.os.SystemClock
import android.util.Log
import android.os.IBinder
import androidx.core.app.NotificationCompat
import com.gtrack.R
import com.gtrack.diagnostic.DiagnosticLog
import com.gtrack.BuildConfig
import com.gtrack.auto.CarWidgetDefaults
import com.gtrack.obd.ObdConnectionState
import com.gtrack.obd.ObdConnector
import com.gtrack.obd.ObdDebugLog
import com.gtrack.gnss.GnssFix
import com.gtrack.gnss.GnssSourceKind
import com.gtrack.gnss.RaceBoxBleClient
import com.gtrack.obd.ObdAlpinePidCatalog
import com.gtrack.obd.ObdPollSnapshot
import com.gtrack.obd.ObdPriorityPoller
import com.gtrack.session.JsonlSessionLogger
import com.gtrack.session.LogSchema
import com.gtrack.obd.ObdConnectorFactory
import com.gtrack.obd.ObdLinkType
import com.gtrack.obd.ObdPidReader
import com.gtrack.obd.ObdPresetCatalog
import com.gtrack.obd.ObdSettingsStore
import com.gtrack.obd.ObdSnapshot
import com.gtrack.track.TrackManager
import com.gtrack.track.circuit.CircuitCatalogRepository
import com.google.android.gms.location.FusedLocationProviderClient
import com.google.android.gms.location.LocationCallback
import com.google.android.gms.location.LocationRequest
import com.google.android.gms.location.LocationResult
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.Priority
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.awaitCancellation
import kotlin.math.cos
import kotlin.random.Random

/**
 * Service de premier plan : acquisition télémétrique, GPS, chronométrage et enregistrement CSV.
 */
class TelemetryService : Service() {

    companion object {
        private const val TAG = "TelemetryService"

        const val ACTION_START = "com.gtrack.telemetry.START"
        const val ACTION_DEMO = "com.gtrack.telemetry.DEMO"
        const val ACTION_STOP = "com.gtrack.telemetry.STOP"
        const val CHANNEL_ID = "gtrack_telemetry"
        const val NOTIFICATION_ID = 1001

        private var instance: TelemetryService? = null

        /** Intervalle min entre deux tentatives de reconnexion ELM327. */
        private const val OBD_RECONNECT_MIN_MS = 12_000L
        private const val OBD_RECONNECT_MAX_MS = 60_000L

        /** Cadence demandée ; un téléphone fournit en pratique environ une position par seconde. */
        private const val GPS_INTERVAL_MS = 200L

        fun getInstance(): TelemetryService? = instance

        /** Valeurs au repos quand aucune session n'est active. */
        fun createIdleSample(): TelemetryData = TelemetryData(
            speedKmh = 0f,
            rpm = 0,
            waterTempC = 0f,
            oilTempC = 0f,
            turboPressureBar = 0f,
            lateralGForce = 0f,
            latitude = 0.0,
            longitude = 0.0,
            lapTimeMs = 0L,
            sectorTimeMs = 0L,
            deltaChronoMs = 0L,
            afr = 0f,
            ignitionAdvanceBtdc = 0f,
            engineLoadPercent = 0f,
            throttlePercent = 0f,
            o2VoltageV = 0f
        )

        fun createDemoSample(): TelemetryData = simulatedSample().copy(
            speedKmh = 142f,
            rpm = 6500,
            waterTempC = 92f,
            oilTempC = 108f,
            turboPressureBar = 1.2f,
            lateralGForce = 1.1f,
            lapTimeMs = 105_320L,
            deltaChronoMs = -1_100L,
            afr = 14.7f,
            ignitionAdvanceBtdc = 24f,
            engineLoadPercent = 85f,
            throttlePercent = 85f,
            o2VoltageV = 0.78f
        )
    }

    private val serviceJob = SupervisorJob()
    /** Une erreur dans une tâche est journalisée au lieu de fermer l'application en roulant. */
    private val scope = CoroutineScope(
        serviceJob + Dispatchers.Default + CoroutineExceptionHandler { _, error ->
            DiagnosticLog.error("SERVICE", "Erreur en arrière-plan", error)
        }
    )

    /** Survit à l'arrêt du service, pour que les fichiers soient toujours clôturés. */
    private val closingScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val _telemetryFlow = MutableStateFlow(simulatedSample())
    val telemetryFlow: StateFlow<TelemetryData> = _telemetryFlow.asStateFlow()

    private val _recordingFlow = MutableStateFlow(false)
    val recordingFlow: StateFlow<Boolean> = _recordingFlow.asStateFlow()

    /** Horodatage du dernier marqueur TOP_SYNCHRO (elapsed session), pour le résumé. */
    private val _lastTopSynchroElapsedMs = MutableStateFlow<Long?>(null)
    val lastTopSynchroElapsedMs: StateFlow<Long?> = _lastTopSynchroElapsedMs.asStateFlow()

    private lateinit var csvLogger: CsvSessionLogger
    private lateinit var fusedLocationClient: FusedLocationProviderClient
    private lateinit var obdSettings: ObdSettingsStore
    private lateinit var obdConnector: ObdConnector
    private lateinit var obdPidReader: ObdPidReader
    private lateinit var obdPoller: ObdPriorityPoller
    private lateinit var jsonlLogger: JsonlSessionLogger
    private lateinit var circuitRepo: CircuitCatalogRepository
    private val raceBox = RaceBoxBleClient()
    private var activeLinkType: ObdLinkType = ObdLinkType.BLE
    private val trackManager = TrackManager()

    /** Horloge monotone de session : base des `elapsed_ms` du log. */
    private var sessionStartElapsedMs = SystemClock.elapsedRealtime()
    private var jsonlMeta: LogSchema.SessionMeta? = null
    private var jsonlJob: Job? = null
    private var jsonlLapJob: Job? = null
    private var raceBoxJob: Job? = null

    val trackState = trackManager.state

    private var acquisitionJob: Job? = null
    private var gpsPollJob: Job? = null
    private var useSimulation = true
    private var obdConfigured = false
    @Volatile private var scanPaused = false
    private var lastLatitude = 0.0
    private var lastLongitude = 0.0
    private var demoProgress = 0.98
    private var demoLastTickMs = 0L
    private var lastReconnectAttemptMs = 0L
    private var obdReconnectBackoffMs = OBD_RECONNECT_MIN_MS

    override fun onCreate() {
        super.onCreate()
        instance = this
        val appContext = applicationContext
        obdSettings = ObdSettingsStore(appContext)
        obdConnector = ObdConnectorFactory.create(appContext, scope, ObdLinkType.BLE)
        obdPidReader = ObdPidReader(obdConnector)
        scope.launch {
            val linkType = obdSettings.getLinkType()
            if (linkType != ObdLinkType.BLE) rebuildObdConnector(linkType)
            obdPidReader.setPreset(ObdPresetCatalog.byId(obdSettings.getPresetId()))
        }
        csvLogger = CsvSessionLogger(appContext)
        jsonlLogger = JsonlSessionLogger(appContext)
        circuitRepo = CircuitCatalogRepository(appContext)
        fusedLocationClient = LocationServices.getFusedLocationProviderClient(appContext)
        createNotificationChannel()
    }

    private fun rebuildObdConnector(linkType: ObdLinkType) {
        if (::obdConnector.isInitialized) {
            obdConnector.disconnect()
        }
        activeLinkType = linkType
        obdConnector = ObdConnectorFactory.create(applicationContext, scope, linkType)
        if (::obdPidReader.isInitialized) {
            obdPidReader = ObdPidReader(obdConnector)
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                stopAcquisition()
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
                return START_NOT_STICKY
            }
            ACTION_DEMO -> startDemoSession()
            ACTION_START -> startObdSession()
            else -> Unit
        }
        return START_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        stopAcquisition()
        if (::obdConnector.isInitialized) obdConnector.disconnect()
        scope.cancel()
        instance = null
        super.onDestroy()
    }

    fun setSimulationEnabled(enabled: Boolean) {
        useSimulation = enabled
    }

    /** `false` quand une session OBD réelle est active (adaptateur configuré). */
    fun isSimulationActive(): Boolean = useSimulation

    fun isObdConfigured(): Boolean = obdConfigured

    /** Session télémétrie réelle via ELM327 (pas la démo). */
    fun isLiveObdSession(): Boolean = obdConfigured && !useSimulation

    fun getObdPollStats(): Pair<Int, Long> =
        obdPidReader.lastPollMatchedCount to obdPidReader.lastPollAtMs

    fun getActivePresetId(): String = obdPidReader.getActivePreset().id

    fun getObdConnector(): ObdConnector = obdConnector

    fun getObdPidReader(): ObdPidReader = obdPidReader

    fun applyObdPreset(presetId: String) {
        obdPidReader.setPreset(ObdPresetCatalog.byId(presetId))
    }

    fun getTrackManager(): TrackManager = trackManager

    /** Circuits préchargés (assets/circuits.json) pour le sélecteur du téléphone. */
    fun availableCircuits() = circuitRepo.circuits()

    /** Snapshot du poller (fraîcheur des métriques) pour la Car App ; null en démo. */
    fun obdPollSnapshot(): ObdPollSnapshot? =
        if (useSimulation) null else if (::obdPoller.isInitialized) obdPoller.snapshot.value else ObdPollSnapshot()

    /** Active un circuit + un layout (SF et secteurs issus du catalogue). */
    fun selectCircuit(circuitId: String, layoutId: String? = null) {
        val id = layoutId ?: circuitRepo.byId(circuitId)?.layouts?.firstOrNull()?.id ?: return
        // Déjà actif (ex. rotation de l'écran) : ne pas remettre le chrono à zéro.
        val current = trackManager.currentGeometry()
        if (current.circuitId == circuitId && current.layoutId == id) return
        circuitRepo.geometry(circuitId, id)?.let { trackManager.setGeometry(it) }
    }

    /** Marqueur explicite de synchronisation vidéo, posé dans le log JSONL. */
    fun markTopSynchro() {
        val epoch = System.currentTimeMillis()
        val elapsed = SystemClock.elapsedRealtime() - sessionStartElapsedMs
        _lastTopSynchroElapsedMs.value = elapsed
        scope.launch { jsonlLogger.markTopSynchro(epoch, elapsed) }
    }

    /** Source GNSS prioritaire : RaceBox BLE (retombée sur le GPS téléphone sinon). */
    fun connectRaceBox(address: String) {
        try {
            val device = BluetoothAdapter.getDefaultAdapter()?.getRemoteDevice(address) ?: return
            raceBox.connect(device)
        } catch (_: SecurityException) {
            ObdDebugLog.logInfo("Permission Bluetooth manquante pour la RaceBox")
        }
    }

    fun isRecording(): Boolean = _recordingFlow.value

    /** Démarre l'enregistrement CSV de la session courante (bouton REC). */
    fun startRecording() {
        if (_recordingFlow.value) return
        _recordingFlow.value = true
        scope.launch {
            csvLogger.startSession()
            val geo = trackManager.currentGeometry()
            val preset = obdPidReader.getActivePreset()
            val meta = LogSchema.SessionMeta(
                sessionId = "gtrack_${System.currentTimeMillis()}",
                startEpochMs = System.currentTimeMillis(),
                startElapsedOriginMs = sessionStartElapsedMs,
                vehicle = LogSchema.VehicleMeta(
                    brand = preset.brand,
                    model = preset.model ?: "—",
                    presetId = preset.id
                ),
                track = LogSchema.TrackMeta(
                    name = geo.name,
                    id = geo.circuitId,
                    latitudeStart = geo.startFinishLine.pointA.latitude,
                    longitudeStart = geo.startFinishLine.pointA.longitude
                ),
                widgetPages = CarWidgetDefaults.twoCarPages().map { page -> page.map { it.id } },
                thresholds = emptyMap(),
                appVersion = BuildConfig.VERSION_NAME
            )
            jsonlMeta = meta
            jsonlLogger.startSession(meta)
        }
    }

    /** Stoppe et clôture les fichiers CSV et JSONL en cours. */
    fun stopRecording() {
        if (!_recordingFlow.value) return
        _recordingFlow.value = false
        closingScope.launch {
            csvLogger.endSession()
            val state = trackManager.state.value
            val theoretical = state.bestSectorTimesMs
                .takeIf { sectors -> sectors.all { it > 0L } }
                ?.sum()
            jsonlLogger.endSession(state.bestLapMs, theoretical)
            jsonlMeta = null
        }
    }

    fun toggleRecording() {
        if (_recordingFlow.value) stopRecording() else startRecording()
    }

    /** Scanne les PID mode 01 supportés par le véhicule (pause le polling le temps du scan). */
    fun startPidScan() {
        if (!::obdConnector.isInitialized) {
            com.gtrack.obd.ObdDebugLog.logInfo("Scan PID indisponible — connecteur non initialisé")
            return
        }
        scope.launch {
            val polling = ::obdPoller.isInitialized && obdPoller.isRunning()
            if (polling) obdPoller.stop() // sinon ses ATSH se mélangent à ceux du scan
            scanPaused = true
            try {
                com.gtrack.obd.ObdPidScanner.scan(obdConnector, readValues = true)
            } finally {
                scanPaused = false
                if (polling) obdPoller.start()
            }
        }
    }

    /** Teste les PID constructeur (mode 22) du profil actif, header par header. */
    fun startMode22Scan() {
        if (!::obdConnector.isInitialized || !::obdPidReader.isInitialized) {
            com.gtrack.obd.ObdDebugLog.logInfo("Scan mode 22 indisponible — connecteur non initialisé")
            return
        }
        val queries = obdPidReader.getActivePreset().queries
        scope.launch {
            val polling = ::obdPoller.isInitialized && obdPoller.isRunning()
            if (polling) obdPoller.stop() // sinon ses ATSH se mélangent à ceux du scan
            scanPaused = true
            try {
                com.gtrack.obd.ObdPidScanner.scanMode22(obdConnector, queries)
            } finally {
                scanPaused = false
                if (polling) obdPoller.start()
            }
        }
    }

    private fun startDemoSession() {
        stopAcquisition()
        _lastTopSynchroElapsedMs.value = null
        demoProgress = 0.98
        demoLastTickMs = 0L
        if (::obdConnector.isInitialized) {
            obdConnector.disconnect()
        }
        useSimulation = true
        obdConfigured = false
        obdReconnectBackoffMs = OBD_RECONNECT_MIN_MS
        if (!startTelemetryForeground(demoMode = true)) {
            stopSelf()
            return
        }
        startAcquisition()
    }

    private fun startObdSession() {
        useSimulation = false
        _lastTopSynchroElapsedMs.value = null
        if (!startTelemetryForeground(demoMode = false)) {
            stopSelf()
            return
        }
        scope.launch {
            stopAcquisition()
            _telemetryFlow.value = createIdleSample()
            obdPidReader.reset()
            ObdDebugLog.clear()
            DiagnosticLog.clearPids()
            ObdDebugLog.logInfo("Démarrage session OBD")
            prepareObdSession()
            startAcquisition()
        }
    }

    /**
     * Mode démo : FGS « location » uniquement.
     * Session OBD : + connectedDevice si permission Bluetooth accordée.
     */
    private fun startTelemetryForeground(demoMode: Boolean): Boolean {
        val notification = buildNotification()
        // Lancée depuis la voiture, la session peut se voir refuser la position : le Bluetooth seul
        // suffit alors pour l'OBD.
        val attempts = listOf(
            foregroundServiceTypes(demoMode),
            ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION,
            ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE
        ).distinct()
        for (types in attempts) {
            try {
                startForeground(NOTIFICATION_ID, notification, types)
                DiagnosticLog.log("SERVICE", "Session au premier plan (types=$types)")
                return true
            } catch (e: Exception) {
                DiagnosticLog.error("SERVICE", "Premier plan refusé (types=$types)", e)
            }
        }
        return false
    }

    private fun foregroundServiceTypes(demoMode: Boolean): Int {
        if (demoMode) return ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION
        val hasBt = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            checkSelfPermission(android.Manifest.permission.BLUETOOTH_CONNECT) ==
                PackageManager.PERMISSION_GRANTED
        } else {
            true
        }
        return if (hasBt) {
            ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION or
                ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE
        } else {
            ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION
        }
    }

    private fun startAcquisition() {
        acquisitionJob?.cancel()
        gpsPollJob?.cancel()
        sessionStartElapsedMs = SystemClock.elapsedRealtime()
        trackManager.resetSession()

        if (!useSimulation && ::obdPoller.isInitialized) {
            obdPoller.start()
            jsonlJob?.cancel()
            jsonlJob = scope.launch {
                obdPoller.samples.collect { sample ->
                    if (_recordingFlow.value) jsonlLogger.append(LogSchema.obd(sample))
                }
            }
            raceBoxJob?.cancel()
            raceBoxJob = scope.launch {
                raceBox.fixes.collect { fix ->
                    if (fix == null) return@collect
                    trackManager.onGpsUpdate(fix.latitude, fix.longitude)
                    if (_recordingFlow.value) jsonlLogger.append(LogSchema.gnss(fix))
                }
            }
        }

        // Événements de tour (les secteurs sont déjà dans TelemetryData / lapHistory)
        jsonlLapJob?.cancel()
        jsonlLapJob = scope.launch {
            var lastLap = 0
            trackManager.state.collect { st ->
                val newest = st.lapHistory.maxByOrNull { it.lapNumber }
                if (newest != null && newest.lapNumber > lastLap && _recordingFlow.value) {
                    lastLap = newest.lapNumber
                    jsonlLogger.append(
                        LogSchema.lap(
                            newest,
                            System.currentTimeMillis(),
                            SystemClock.elapsedRealtime() - sessionStartElapsedMs
                        )
                    )
                }
            }
        }

        acquisitionJob = scope.launch {
            while (isActive) {
                if (scanPaused) {
                    delay(80)
                    continue
                }
                if (!useSimulation) {
                    ensureObdConnected()
                }
                val sample = if (useSimulation) {
                    buildSimulatedSample()
                } else {
                    readFromObdAndGps()
                }
                _telemetryFlow.value = sample
                if (_recordingFlow.value) {
                    csvLogger.append(sample)
                }
                delay(if (useSimulation) 100L else 30L)
            }
        }
        if (!useSimulation && hasLocationPermission()) {
            gpsPollJob = scope.launch { followGps() }
        }
    }

    private fun stopAcquisition() {
        acquisitionJob?.cancel()
        acquisitionJob = null
        gpsPollJob?.cancel()
        gpsPollJob = null
        jsonlJob?.cancel()
        jsonlJob = null
        jsonlLapJob?.cancel()
        jsonlLapJob = null
        raceBoxJob?.cancel()
        raceBoxJob = null
        if (::obdPoller.isInitialized) obdPoller.stop()
        stopRecording()
    }

    private fun hasLocationPermission(): Boolean =
        checkSelfPermission(android.Manifest.permission.ACCESS_FINE_LOCATION) ==
            PackageManager.PERMISSION_GRANTED

    /** GPS continu en haute précision : le chrono dépend de chaque passage de ligne. */
    private suspend fun followGps() {
        var first = true
        val callback = object : LocationCallback() {
            override fun onLocationResult(result: LocationResult) {
                result.locations.forEach { location ->
                    if (first) {
                        first = false
                        DiagnosticLog.log("GPS", "Première position, précision ${location.accuracy.toInt()} m")
                    }
                    onPhoneLocation(location)
                }
            }
        }
        val request = LocationRequest.Builder(Priority.PRIORITY_HIGH_ACCURACY, GPS_INTERVAL_MS)
            .setMinUpdateIntervalMillis(GPS_INTERVAL_MS)
            .build()
        try {
            fusedLocationClient.requestLocationUpdates(request, callback, mainLooper)
            awaitCancellation()
        } catch (_: SecurityException) {
            DiagnosticLog.log("GPS", "Autorisation de position manquante")
        } finally {
            fusedLocationClient.removeLocationUpdates(callback)
        }
    }

    private fun onPhoneLocation(location: Location) {
        lastLatitude = location.latitude
        lastLongitude = location.longitude
        // Instant réel de la mesure, et non celui de sa réception.
        val ageMs = (SystemClock.elapsedRealtimeNanos() - location.elapsedRealtimeNanos) / 1_000_000L
        val epochMs = System.currentTimeMillis() - ageMs.coerceAtLeast(0L)
        trackManager.onGpsUpdate(location.latitude, location.longitude, epochMs)
        if (!_recordingFlow.value) return
        val fix = GnssFix(
            epochMs = epochMs,
            elapsedMs = SystemClock.elapsedRealtime() - sessionStartElapsedMs,
            latitude = location.latitude,
            longitude = location.longitude,
            altitudeMslM = location.altitude.toFloat(),
            speedKmh = location.speed * 3.6f,
            headingDeg = location.bearing,
            accuracyM = if (location.hasAccuracy()) location.accuracy else 0f,
            satellites = 0,
            fixOk = true,
            source = GnssSourceKind.PHONE_GPS
        )
        scope.launch { jsonlLogger.append(LogSchema.gnss(fix)) }
    }

    private suspend fun prepareObdSession() {
        val address = obdSettings.getDeviceAddress()
        val linkType = obdSettings.getLinkType()
        if (linkType != activeLinkType) {
            rebuildObdConnector(linkType)
        }
        obdConfigured = !address.isNullOrBlank()
        useSimulation = !obdConfigured
        if (obdConfigured) {
            val preset = ObdPresetCatalog.byId(obdSettings.getPresetId())
            obdPidReader.setPreset(preset)
            obdConnector.disconnect()
            delay(400)
            obdConnector.bindDeviceAddress(address!!)
            obdConnector.connect()
        }
        // Poller priorisé : toutes les métriques utiles sont actives en logging.
        if (obdConfigured) {
            val metrics = ObdAlpinePidCatalog.allMetricKeys()
            obdPoller = ObdPriorityPoller(obdConnector, scope)
            obdPoller.configure(metrics, metrics)
            obdPoller.startSession()
        }
    }

    private fun ensureObdConnected() {
        if (!obdConfigured || useSimulation) return
        val state = obdConnector.connectionState.value
        if (state == ObdConnectionState.CONNECTED) {
            obdReconnectBackoffMs = OBD_RECONNECT_MIN_MS
            return
        }
        if (state == ObdConnectionState.CONNECTING) return
        val now = System.currentTimeMillis()
        if (now - lastReconnectAttemptMs < obdReconnectBackoffMs) return
        lastReconnectAttemptMs = now
        Log.d(TAG, "OBD reconnect attempt (backoff=${obdReconnectBackoffMs}ms)")
        obdConnector.connect()
        obdReconnectBackoffMs =
            (obdReconnectBackoffMs * 1.5).toLong().coerceAtMost(OBD_RECONNECT_MAX_MS)
    }

    private suspend fun readFromObdAndGps(): TelemetryData {
        val track = trackManager.state.value
        val prev = _telemetryFlow.value
        val obd: ObdSnapshot = if (::obdPoller.isInitialized && obdPoller.isRunning()) {
            obdPoller.snapshot.value.values
        } else {
            obdPidReader.poll()
        }
        return prev.copy(
            speedKmh = obd.speedKmh ?: prev.speedKmh,
            rpm = obd.rpm ?: prev.rpm,
            waterTempC = obd.waterTempC ?: prev.waterTempC,
            oilTempC = obd.oilTempC ?: prev.oilTempC,
            turboPressureBar = obd.turboPressureBar ?: prev.turboPressureBar,
            afr = obd.afr ?: prev.afr,
            ignitionAdvanceBtdc = obd.ignitionAdvanceBtdc ?: prev.ignitionAdvanceBtdc,
            engineLoadPercent = obd.engineLoadPercent ?: prev.engineLoadPercent,
            throttlePercent = obd.throttlePercent ?: prev.throttlePercent,
            o2VoltageV = obd.o2VoltageV ?: prev.o2VoltageV,
            pedalPercent = obd.pedalPercent ?: prev.pedalPercent,
            steeringAngleDeg = obd.steeringAngleDeg ?: prev.steeringAngleDeg,
            battCurrentA = obd.battCurrentA ?: prev.battCurrentA,
            battSocPct = obd.battSocPct ?: prev.battSocPct,
            battTempC = obd.battTempC ?: prev.battTempC,
            battVoltV = obd.battVoltV ?: prev.battVoltV,
            fuelLiters = obd.fuelLiters ?: prev.fuelLiters,
            engineTorqueNm = obd.engineTorqueNm ?: prev.engineTorqueNm,
            intakePressureMbar = obd.intakePressureMbar ?: prev.intakePressureMbar,
            atmoPressureMbar = obd.atmoPressureMbar ?: prev.atmoPressureMbar,
            brakePressureBar = obd.brakePressureBar ?: prev.brakePressureBar,
            oilPressureBar = obd.oilPressureBar ?: prev.oilPressureBar,
            gear = obd.gear ?: prev.gear,
            gearPre = obd.gearPre ?: prev.gearPre,
            intakeTempC = obd.intakeTempC ?: prev.intakeTempC,
            catTempC = obd.catTempC ?: prev.catTempC,
            extTempC = obd.extTempC ?: prev.extTempC,
            egtC = obd.egtC ?: prev.egtC,
            gearboxOilTempC = obd.gearboxOilTempC ?: prev.gearboxOilTempC,
            tirePressureFLBar = obd.tirePressureFLBar ?: prev.tirePressureFLBar,
            tirePressureFRBar = obd.tirePressureFRBar ?: prev.tirePressureFRBar,
            tirePressureRLBar = obd.tirePressureRLBar ?: prev.tirePressureRLBar,
            tirePressureRRBar = obd.tirePressureRRBar ?: prev.tirePressureRRBar,
            tireTempFLC = obd.tireTempFLC ?: prev.tireTempFLC,
            tireTempFRC = obd.tireTempFRC ?: prev.tireTempFRC,
            tireTempRLC = obd.tireTempRLC ?: prev.tireTempRLC,
            tireTempRRC = obd.tireTempRRC ?: prev.tireTempRRC,
            tpmsFL = obd.tpmsFL ?: prev.tpmsFL,
            tpmsFR = obd.tpmsFR ?: prev.tpmsFR,
            tpmsRL = obd.tpmsRL ?: prev.tpmsRL,
            tpmsRR = obd.tpmsRR ?: prev.tpmsRR,
            latitude = lastLatitude,
            longitude = lastLongitude,
            lapTimeMs = track.currentLapMs,
            sectorTimeMs = track.currentSectorMs,
            deltaChronoMs = track.deltaChronoMs,
            sectorIndex = track.sectorIndex,
            sectorDeltaPositive = track.sectorFasterThanBest,
            timestampEpochMs = System.currentTimeMillis()
        )
    }

    private fun buildSimulatedSample(): TelemetryData {
        val base = simulatedSample()
        val now = System.currentTimeMillis()
        val elapsedMs = if (demoLastTickMs == 0L) 0L else (now - demoLastTickMs).coerceIn(0L, 1_000L)
        demoLastTickMs = now
        val geometry = trackManager.currentGeometry()
        val outline = geometry.circuitOutline
        val position = if (outline.size >= 2) {
            demoProgress = (demoProgress + elapsedMs / 102_000.0) % 1.0
            pointOnOutline(outline, demoProgress)
        } else {
            null
        }
        if (position != null) {
            trackManager.onGpsUpdate(position.first, position.second, now)
        }
        val updatedTrack = trackManager.state.value
        val throttle = 40f + Random.nextFloat() * 60f
        val speed = 80f + Random.nextFloat() * 120f
        val turbo = 0.5f + Random.nextFloat() * 1.5f
        val atmo = 1008f + Random.nextFloat() * 12f
        val gear = when {
            speed < 30f -> 1
            speed < 60f -> 2
            speed < 95f -> 3
            speed < 130f -> 4
            speed < 170f -> 5
            else -> 6
        }
        return base.copy(
            lapTimeMs = updatedTrack.currentLapMs,
            sectorTimeMs = updatedTrack.currentSectorMs,
            deltaChronoMs = updatedTrack.deltaChronoMs,
            sectorIndex = updatedTrack.sectorIndex,
            sectorDeltaPositive = updatedTrack.sectorFasterThanBest,
            speedKmh = speed,
            rpm = 3000 + Random.nextInt(4000),
            lateralGForce = Random.nextFloat() * 2.5f - 1.25f,
            waterTempC = 88f + Random.nextFloat() * 20f,
            oilTempC = 95f + Random.nextFloat() * 28f,
            turboPressureBar = turbo,
            afr = 12.5f + Random.nextFloat() * 3f,
            ignitionAdvanceBtdc = 18f + Random.nextFloat() * 12f,
            engineLoadPercent = throttle,
            throttlePercent = throttle,
            o2VoltageV = 0.6f + Random.nextFloat() * 0.35f,
            pedalPercent = throttle,
            steeringAngleDeg = Random.nextFloat() * 360f - 180f,
            battCurrentA = 20f + Random.nextFloat() * 100f,
            battSocPct = 65f + Random.nextFloat() * 25f,
            battTempC = 28f + Random.nextFloat() * 12f,
            battVoltV = 13.6f + Random.nextFloat() * 0.8f,
            fuelLiters = 18f + Random.nextFloat() * 22f,
            engineTorqueNm = 80f + Random.nextFloat() * 240f,
            intakePressureMbar = atmo + turbo * 1000f,
            atmoPressureMbar = atmo,
            brakePressureBar = Random.nextFloat() * 30f,
            oilPressureBar = 2.5f + Random.nextFloat() * 2.5f,
            gear = gear,
            gearPre = gear,
            intakeTempC = 28f + Random.nextFloat() * 18f,
            catTempC = 350f + Random.nextFloat() * 350f,
            extTempC = 12f + Random.nextFloat() * 12f,
            egtC = 400f + Random.nextFloat() * 400f,
            gearboxOilTempC = 60f + Random.nextFloat() * 35f,
            tirePressureFLBar = 2.2f + Random.nextFloat() * 0.35f,
            tirePressureFRBar = 2.2f + Random.nextFloat() * 0.35f,
            tirePressureRLBar = 2.1f + Random.nextFloat() * 0.35f,
            tirePressureRRBar = 2.1f + Random.nextFloat() * 0.35f,
            tireTempFLC = 45f + Random.nextFloat() * 30f,
            tireTempFRC = 45f + Random.nextFloat() * 30f,
            tireTempRLC = 42f + Random.nextFloat() * 30f,
            tireTempRRC = 42f + Random.nextFloat() * 30f,
            tpmsFL = 0f,
            tpmsFR = 0f,
            tpmsRL = 0f,
            tpmsRR = 0f,
            latitude = position?.first ?: base.latitude,
            longitude = position?.second ?: base.longitude
        )
    }

    /** Point interpolé le long du tracé (distance réelle, projection équirectangulaire). */
    private fun pointOnOutline(outline: List<com.gtrack.track.GeoPoint>, fraction: Double): Pair<Double, Double> {
        if (outline.size < 2) return 0.0 to 0.0
        val segments = ArrayList<Double>(outline.size - 1)
        var total = 0.0
        for (i in 0 until outline.size - 1) {
            val a = outline[i]
            val b = outline[i + 1]
            val lat = Math.toRadians((a.latitude + b.latitude) / 2.0)
            val dx = (b.longitude - a.longitude) * 111_320.0 * cos(lat)
            val dy = (b.latitude - a.latitude) * 111_320.0
            val len = kotlin.math.hypot(dx, dy)
            segments.add(len)
            total += len
        }
        if (total <= 0.0) return outline.first().latitude to outline.first().longitude
        var target = ((fraction % 1.0 + 1.0) % 1.0) * total
        for (i in segments.indices) {
            if (target <= segments[i]) {
                val t = if (segments[i] <= 0.0) 0.0 else target / segments[i]
                val a = outline[i]
                val b = outline[i + 1]
                return (a.latitude + (b.latitude - a.latitude) * t) to
                    (a.longitude + (b.longitude - a.longitude) * t)
            }
            target -= segments[i]
        }
        val last = outline.last()
        return last.latitude to last.longitude
    }

    private fun createNotificationChannel() {
        val channel = NotificationChannel(
            CHANNEL_ID,
            getString(R.string.notification_channel_telemetry),
            NotificationManager.IMPORTANCE_LOW
        )
        getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
    }

    private fun buildNotification(): Notification =
        NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle(getString(R.string.app_name))
            .setContentText(getString(R.string.notification_telemetry_running))
            .setSmallIcon(R.drawable.ic_launcher_foreground)
            .setOngoing(true)
            .build()
}

private fun simulatedSample(): TelemetryData = TelemetryData(
    speedKmh = 0f,
    rpm = 800,
    waterTempC = 85f,
    oilTempC = 95f,
    turboPressureBar = 0.8f,
    lateralGForce = 0f,
    latitude = 47.2235,
    longitude = 14.7600,
    lapTimeMs = 0L,
    sectorTimeMs = 0L,
    deltaChronoMs = 0L,
    afr = 14.7f,
    ignitionAdvanceBtdc = 18f,
    engineLoadPercent = 0f,
    throttlePercent = 0f,
    o2VoltageV = 0.45f,
    pedalPercent = 0f,
    steeringAngleDeg = 0f,
    battCurrentA = 35f,
    battSocPct = 78f,
    battTempC = 30f,
    battVoltV = 14.1f,
    fuelLiters = 32f,
    engineTorqueNm = 0f,
    intakePressureMbar = 1013f,
    atmoPressureMbar = 1013f,
    brakePressureBar = 0f,
    oilPressureBar = 3.2f,
    gear = 0,
    gearPre = 0,
    intakeTempC = 32f,
    catTempC = 420f,
    extTempC = 18f,
    egtC = 450f,
    gearboxOilTempC = 72f,
    tirePressureFLBar = 2.4f,
    tirePressureFRBar = 2.4f,
    tirePressureRLBar = 2.3f,
    tirePressureRRBar = 2.3f,
    tireTempFLC = 55f,
    tireTempFRC = 55f,
    tireTempRLC = 52f,
    tireTempRRC = 52f,
    tpmsFL = 0f,
    tpmsFR = 0f,
    tpmsRL = 0f,
    tpmsRR = 0f
)
