package com.gtrack.session

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Environment
import android.provider.MediaStore
import com.gtrack.track.LapResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.BufferedWriter
import java.io.OutputStreamWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Enregistreur JSONL : `Documents/G-Track/gtrack_<date>.jsonl` + un `_summary.json`.
 *
 * Les lignes sont écrites au fil de l'eau (flush à chaque événement) pour survivre
 * à une coupure battery/app. Le CSV DashWare existant reste disponible en parallèle :
 * le JSONL est la source structurée pour l'outil d'incrustation vidéo.
 */
class JsonlSessionLogger(private val context: Context) {

    private var writer: BufferedWriter? = null
    private var sessionUri: Uri? = null
    private var meta: LogSchema.SessionMeta? = null
    private val laps = ArrayList<LapResult>()
    private val markers = ArrayList<Pair<String, Long>>()

    suspend fun startSession(sessionMeta: LogSchema.SessionMeta): Uri? = withContext(Dispatchers.IO) {
        endSessionInternal(null, null, System.currentTimeMillis())
        meta = sessionMeta
        laps.clear()
        markers.clear()
        val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date(sessionMeta.startEpochMs))
        val uri = createFile("gtrack_$stamp.jsonl", "application/jsonl")
            ?: return@withContext null
        sessionUri = uri
        writer = openWriter(uri)
        writer?.apply {
            write(LogSchema.header(sessionMeta))
            newLine()
            flush()
        }
        // Visible tout de suite : une coupure en roulant ne doit pas laisser un fichier caché.
        finalize(uri)
        uri
    }

    suspend fun append(line: String) = withContext(Dispatchers.IO) {
        writer?.apply {
            write(line)
            newLine()
            flush()
        }
        Unit
    }

    /** Bouton « Top Synchro » : marqueur explicite + conservé dans le résumé. */
    suspend fun markTopSynchro(epochMs: Long, elapsedMs: Long) {
        markers.add("TOP_SYNCHRO" to epochMs)
        append(LogSchema.marker("TOP_SYNCHRO", epochMs, elapsedMs))
    }

    suspend fun markCustom(label: String, epochMs: Long, elapsedMs: Long) {
        markers.add(label to epochMs)
        append(LogSchema.marker(label, epochMs, elapsedMs))
    }

    suspend fun recordLap(lap: LapResult, elapsedMs: Long) {
        laps.add(lap)
        append(LogSchema.lap(lap, elapsedMs))
    }

    suspend fun recordSector(
        epochMs: Long,
        elapsedMs: Long,
        lapNumber: Int,
        sectorIndex: Int,
        durationMs: Long
    ) = append(LogSchema.sector(epochMs, elapsedMs, lapNumber, sectorIndex, durationMs))

    suspend fun endSession(bestLapMs: Long?, theoreticalBestMs: Long?) = withContext(Dispatchers.IO) {
        val now = System.currentTimeMillis()
        append(LogSchema.end(now, now - (meta?.startEpochMs ?: now)))
        endSessionInternal(bestLapMs, theoreticalBestMs, now)
    }

    private suspend fun endSessionInternal(
        best: Long?,
        theoretical: Long?,
        endEpochMs: Long
    ) = withContext(Dispatchers.IO) {
        try {
            writer?.flush()
            writer?.close()
        } catch (_: Exception) {
        }
        writer = null
        val header = meta
        if (header != null && (best != null || theoretical != null || laps.isNotEmpty())) {
            try {
                val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date(header.startEpochMs))
                val summaryUri = createFile("gtrack_${stamp}_summary.json", "application/json")
                summaryUri?.let { uri ->
                    openWriter(uri)?.use { w ->
                        w.write(LogSchema.summary(header, laps, best, theoretical, markers, endEpochMs))
                        w.flush()
                    }
                    finalize(uri)
                }
            } catch (_: Exception) {
            }
        }
        sessionUri?.let { finalize(it) }
        sessionUri = null
        meta = null
    }

    private fun createFile(displayName: String, mime: String): Uri? {
        val resolver = context.contentResolver
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, displayName)
            put(MediaStore.MediaColumns.MIME_TYPE, mime)
            put(
                MediaStore.MediaColumns.RELATIVE_PATH,
                "${Environment.DIRECTORY_DOCUMENTS}/$SUBFOLDER"
            )
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }
        val collection = MediaStore.Files.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
        return resolver.insert(collection, values)
    }

    private fun openWriter(uri: Uri): BufferedWriter? =
        context.contentResolver.openOutputStream(uri, "w")?.let {
            BufferedWriter(OutputStreamWriter(it, Charsets.UTF_8))
        }

    private fun finalize(uri: Uri) {
        try {
            context.contentResolver.update(
                uri,
                ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) },
                null,
                null
            )
        } catch (_: Exception) {
        }
    }

    fun currentSessionUri(): Uri? = sessionUri

    private companion object {
        const val SUBFOLDER = "G-Track"
    }
}
