package com.gtrack.diagnostic

import android.content.Context
import android.util.Log
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.LinkedHashMap
import java.util.Locale
import java.util.concurrent.Executors

/**
 * Journal persistant (survit à un plantage) : échanges ELM327, Android Auto, erreurs.
 * Rien n'est envoyé automatiquement : il est joint au rapport partagé par l'utilisateur.
 */
object DiagnosticLog {

    data class PidStat(
        val header: String,
        val command: String,
        val ok: Int,
        val failed: Int,
        val lastResponse: String?
    )

    private const val TAG = "GTrackDiag"
    private const val MAX_FILE_BYTES = 1_500_000L

    private val io = Executors.newSingleThreadExecutor { r -> Thread(r, "gtrack-diag").apply { isDaemon = true } }
    private val pidStats = LinkedHashMap<String, PidStat>()
    private val facts = LinkedHashMap<String, String>()
    @Volatile private var dir: File? = null

    private val current get() = dir?.let { File(it, "journal.log") }
    private val previous get() = dir?.let { File(it, "journal_precedent.log") }
    private val crash get() = dir?.let { File(it, "plantage.txt") }

    fun init(context: Context) {
        dir = File(context.filesDir, "diagnostic").apply { mkdirs() }
        val default = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            try {
                crash?.writeText("${now()} [${thread.name}]\n${Log.getStackTraceString(error)}")
            } catch (_: Throwable) {
            }
            default?.uncaughtException(thread, error)
        }
        log("APP", "Démarrage de l'application")
    }

    fun log(tag: String, message: String) {
        if (dir == null) return
        val line = "${now()} $tag  $message\n"
        io.execute {
            try {
                val file = current ?: return@execute
                if (file.length() > MAX_FILE_BYTES) {
                    previous?.delete()
                    previous?.let { file.renameTo(it) }
                }
                file.appendText(line)
            } catch (_: Exception) {
            }
        }
    }

    fun error(tag: String, message: String, error: Throwable) {
        Log.e(TAG, "$tag $message", error)
        log(tag, "$message : ${Log.getStackTraceString(error).take(2_000)}")
    }

    /** Fait marquant à valeur unique (taille de l'écran voiture, hôte…). */
    fun fact(key: String, value: String) {
        val changed = synchronized(facts) { facts.put(key, value) != value }
        if (changed) log("INFO", "$key = $value")
    }

    fun recordPid(header: String, command: String, response: String?, ok: Boolean) {
        val key = "$header/$command"
        synchronized(pidStats) {
            val old = pidStats[key]
            pidStats[key] = PidStat(
                header = header,
                command = command,
                ok = (old?.ok ?: 0) + if (ok) 1 else 0,
                failed = (old?.failed ?: 0) + if (ok) 0 else 1,
                lastResponse = maskPrivate(command, response)
            )
        }
    }

    fun clearPids() = synchronized(pidStats) { pidStats.clear() }

    fun pids(): List<PidStat> = synchronized(pidStats) { pidStats.values.toList() }

    fun facts(): Map<String, String> = synchronized(facts) { LinkedHashMap(facts) }

    fun crashText(): String? = crash?.takeIf { it.exists() }?.readText()

    /** Lignes du journal, la plus ancienne d'abord. À appeler hors du thread principal. */
    fun lines(): List<String> {
        io.submit {}.get()
        return listOfNotNull(previous, current).filter { it.exists() }.flatMap { it.readLines() }
    }

    /** Le numéro de châssis (0902) ne doit jamais sortir du téléphone. */
    fun maskPrivate(command: String, response: String?): String? =
        if (response != null && command.trim().startsWith("09")) "(masqué)" else response

    private fun now(): String = SimpleDateFormat("MM-dd HH:mm:ss.SSS", Locale.US).format(Date())
}
