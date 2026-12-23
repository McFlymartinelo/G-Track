package com.gtrack.diagnostic

import android.Manifest
import android.bluetooth.BluetoothManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import com.gtrack.BuildConfig
import com.gtrack.obd.ObdPidScanner
import com.gtrack.obd.ObdSettingsStore
import com.gtrack.telemetry.TelemetryService
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Rapport texte lisible, sans position GPS, ni numéro de châssis, ni adresse Bluetooth complète. */
object DiagnosticReport {

    private const val HEAD_LINES = 600
    private const val TAIL_LINES = 6_000

    suspend fun share(context: Context) {
        val file = withContext(Dispatchers.IO) { write(context) }
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.files", file)
        val send = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_STREAM, uri)
            putExtra(Intent.EXTRA_SUBJECT, "Diagnostic G-Track")
            clipData = android.content.ClipData.newRawUri("Diagnostic G-Track", uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        context.startActivity(
            Intent.createChooser(send, "Envoyer le diagnostic").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        )
    }

    private suspend fun write(context: Context): File {
        val folder = File(context.cacheDir, "rapports").apply { mkdirs() }
        folder.listFiles()?.forEach { it.delete() }
        val stamp = SimpleDateFormat("yyyyMMdd_HHmm", Locale.US).format(Date())
        return File(folder, "gtrack_diagnostic_$stamp.txt").apply { writeText(build(context)) }
    }

    suspend fun build(context: Context): String = buildString {
        val settings = ObdSettingsStore(context)
        val service = TelemetryService.getInstance()
        appendLine("DIAGNOSTIC G-TRACK ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE}, ${BuildConfig.BUILD_TYPE})")
        appendLine("Date : ${Date()}")
        appendLine("Téléphone : ${Build.MANUFACTURER} ${Build.MODEL}, Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})")
        appendLine("Android Auto : ${packageVersion(context, "com.google.android.projection.gearhead")}")
        appendLine("Installée par : ${installer(context)}")
        appendLine()
        appendLine("== Autorisations ==")
        permissions().forEach { (label, name) ->
            val granted = ContextCompat.checkSelfPermission(context, name) == PackageManager.PERMISSION_GRANTED
            appendLine("$label : ${if (granted) "oui" else "NON"}")
        }
        appendLine()
        appendLine("== Boîtier OBD ==")
        val address = settings.getDeviceAddress()
        appendLine("Type de liaison : ${settings.getLinkType()}")
        appendLine("Boîtier choisi : ${deviceName(context, address)} (${maskAddress(address)})")
        appendLine("Bluetooth activé : ${bluetoothEnabled(context)}")
        appendLine("Session : ${sessionLabel(service)}")
        appendLine("Liaison : ${service?.getObdConnector()?.connectionState?.value ?: "—"}")
        service?.obdPollSnapshot()?.let { poll ->
            appendLine("Cycle n° ${poll.cycleIndex}, durée ${poll.lastCycleDurationMs} ms, ${poll.matched}/${poll.attempted} réponses, ${poll.disabledCount} désactivés")
            appendLine("États : " + poll.status.toSortedMap().entries.joinToString { "${it.key}=${it.value}" })
        }
        appendLine()
        appendLine("== Réponses par commande (calculateur / commande : réussies / échouées) ==")
        val pids = DiagnosticLog.pids()
        if (pids.isEmpty()) appendLine("Aucune commande envoyée depuis l'ouverture de l'app.")
        pids.forEach {
            val name = ObdPidScanner.knownName(it.command) ?: ""
            appendLine("${it.header} / ${it.command} : ${it.ok} / ${it.failed}  ${clean(it.lastResponse)}  $name")
        }
        appendLine()
        appendLine("== Écran de la voiture ==")
        val facts = DiagnosticLog.facts()
        if (facts.isEmpty()) appendLine("Android Auto n'a pas ouvert G-Track depuis l'ouverture de l'app.")
        facts.forEach { (key, value) -> appendLine("$key : $value") }
        appendLine()
        appendLine("== Dernier plantage ==")
        appendLine(DiagnosticLog.crashText() ?: "Aucun")
        appendLine()
        appendLine("== Journal ==")
        val lines = DiagnosticLog.lines()
        if (lines.size <= HEAD_LINES + TAIL_LINES) {
            lines.forEach { appendLine(it) }
        } else {
            lines.take(HEAD_LINES).forEach { appendLine(it) }
            appendLine("… ${lines.size - HEAD_LINES - TAIL_LINES} lignes omises …")
            lines.takeLast(TAIL_LINES).forEach { appendLine(it) }
        }
    }

    private fun sessionLabel(service: TelemetryService?): String = when {
        service == null -> "arrêtée"
        service.isSimulationActive() -> "démo"
        else -> "réelle"
    }

    private fun permissions(): List<Pair<String, String>> = buildList {
        add("Position précise" to Manifest.permission.ACCESS_FINE_LOCATION)
        if (Build.VERSION.SDK_INT >= 31) {
            add("Bluetooth connexion" to Manifest.permission.BLUETOOTH_CONNECT)
            add("Bluetooth recherche" to Manifest.permission.BLUETOOTH_SCAN)
        }
        if (Build.VERSION.SDK_INT >= 33) add("Notifications" to Manifest.permission.POST_NOTIFICATIONS)
    }

    private fun packageVersion(context: Context, name: String): String = try {
        context.packageManager.getPackageInfo(name, 0).versionName ?: "version inconnue"
    } catch (_: PackageManager.NameNotFoundException) {
        "non trouvé"
    }

    private fun installer(context: Context): String = try {
        if (Build.VERSION.SDK_INT >= 30) {
            context.packageManager.getInstallSourceInfo(context.packageName).installingPackageName
        } else {
            @Suppress("DEPRECATION")
            context.packageManager.getInstallerPackageName(context.packageName)
        } ?: "fichier APK"
    } catch (_: Exception) {
        "inconnu"
    }

    private fun bluetoothEnabled(context: Context): String =
        when (context.getSystemService(BluetoothManager::class.java)?.adapter?.isEnabled) {
            true -> "oui"
            false -> "NON"
            null -> "absent"
        }

    private fun deviceName(context: Context, address: String?): String = try {
        if (address == null) "aucun"
        else context.getSystemService(BluetoothManager::class.java)?.adapter
            ?.getRemoteDevice(address)?.name ?: "nom inconnu"
    } catch (_: Exception) {
        "nom illisible"
    }

    internal fun maskAddress(address: String?): String =
        if (address == null || address.length < 8) "—" else address.take(8) + ":**:**:**"

    private fun clean(response: String?): String =
        response?.replace(Regex("[\\r\\n]+"), " ")?.trim()?.take(80) ?: "(aucune réponse)"
}
