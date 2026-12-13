package com.pitchpulse.app.data.file

import com.pitchpulse.app.data.model.TrackPoint
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import java.io.File
import java.io.FileOutputStream
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.UUID

/** Reads and writes per-match JSONL tracks under `filesDir/tracks/{matchId}.jsonl`. */
class TrackFileStore(filesDir: File) {

    data class ParseResult(val points: List<TrackPoint>, val skippedLines: Int)

    private val dir = File(filesDir, "tracks").apply { mkdirs() }

    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
        coerceInputValues = true
        // Every line must carry all 7 contract fields, even when equal to the Kotlin default.
        encodeDefaults = true
    }

    fun fileFor(matchId: String) = File(dir, "$matchId.jsonl")

    fun newRevision(matchId: String) = File(dir, "$matchId.${UUID.randomUUID()}.jsonl")

    suspend fun write(file: File, points: List<TrackPoint>) = withContext(Dispatchers.IO) {
        val parent = file.parentFile
        if (parent != null && !parent.exists()) parent.mkdirs()
        val tmp = File(parent ?: dir, ".${file.name}.${UUID.randomUUID()}.tmp")
        try {
            FileOutputStream(tmp).use { fos ->
                fos.bufferedWriter().use { w ->
                    for (p in points) {
                        w.write(json.encodeToString(TrackPoint.serializer(), p))
                        w.newLine()
                    }
                    w.flush()
                    fos.fd.sync()
                }
            }
            moveAtomically(tmp, file)
        } catch (e: Exception) {
            tmp.delete()
            throw e
        }
    }

    private fun moveAtomically(tmp: File, target: File) {
        try {
            Files.move(
                tmp.toPath(),
                target.toPath(),
                StandardCopyOption.ATOMIC_MOVE,
                StandardCopyOption.REPLACE_EXISTING,
            )
        } catch (_: AtomicMoveNotSupportedException) {
            Files.move(tmp.toPath(), target.toPath())
        }
    }

    suspend fun write(matchId: String, points: List<TrackPoint>) = write(fileFor(matchId), points)

    suspend fun read(matchId: String): List<TrackPoint> = readFile(fileFor(matchId).name)

    suspend fun readFile(name: String): List<TrackPoint> = parse(File(dir, name)).points

    /** Lenient parse: blank or malformed lines are skipped and counted. */
    suspend fun parse(file: File): ParseResult = withContext(Dispatchers.IO) {
        if (!file.exists()) return@withContext ParseResult(emptyList(), 0)
        val points = ArrayList<TrackPoint>()
        var skipped = 0
        file.bufferedReader().useLines { lines ->
            for (line in lines) {
                val trimmed = line.trim()
                if (trimmed.isEmpty()) continue
                val p = runCatching { json.decodeFromString(TrackPoint.serializer(), trimmed) }.getOrNull()
                if (p == null || !isPlausible(p)) skipped++ else points += p
            }
        }
        ParseResult(points, skipped)
    }

    fun deleteFile(name: String) {
        File(dir, name).delete()
    }

    private fun isPlausible(p: TrackPoint) =
        p.t > 0 && p.lat in -90.0..90.0 && p.lng in -180.0..180.0 && !(p.lat == 0.0 && p.lng == 0.0)
}
