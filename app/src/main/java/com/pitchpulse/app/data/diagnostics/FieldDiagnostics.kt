package com.pitchpulse.app.data.diagnostics

import android.content.Context
import android.net.Uri
import android.util.Log
import com.pitchpulse.app.BuildConfig
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.time.OffsetDateTime
import java.time.format.DateTimeFormatter
import java.util.concurrent.Executors

internal object FieldDiagnostics {
    private const val FILE_BYTES = 256 * 1024L
    private const val TAG = "PitchPulseField"
    private val writer by lazy {
        Executors.newSingleThreadExecutor { task -> Thread(task, "PitchPulseFieldLog") }.asCoroutineDispatcher()
    }
    private val scope by lazy { CoroutineScope(SupervisorJob() + writer) }

    inline fun record(context: Context, event: () -> String) {
        if (!BuildConfig.FIELD_DIAGNOSTICS) return
        enqueue(context.applicationContext, event())
    }

    private fun enqueue(context: Context, event: String) {
        val time = OffsetDateTime.now().format(DateTimeFormatter.ISO_OFFSET_DATE_TIME)
        val line = "$time $event\n".toByteArray(Charsets.UTF_8)
        scope.launch {
            try {
                val dir = File(context.noBackupFilesDir, "field-diagnostics")
                if (!dir.isDirectory && !dir.mkdirs()) throw IOException("Could not create log directory")
                val current = File(dir, "current.txt")
                if (current.length() + line.size > FILE_BYTES) {
                    Files.move(current.toPath(), File(dir, "previous.txt").toPath(), StandardCopyOption.REPLACE_EXISTING)
                }
                current.appendBytes(line)
            } catch (failure: IOException) {
                Log.w(TAG, "Field log write failed (${failure.javaClass.simpleName})")
            }
        }
    }

    suspend fun export(context: Context, destination: Uri) {
        check(BuildConfig.FIELD_DIAGNOSTICS)
        withContext(writer) {
            val dir = File(context.noBackupFilesDir, "field-diagnostics")
            val files = listOf("previous.txt", "current.txt").map { File(dir, it) }.filter { it.isFile }
            if (files.isEmpty()) throw IOException("No events recorded")
            val output = context.contentResolver.openOutputStream(destination, "wt")
                ?: throw IOException("No output stream")
            output.use { stream ->
                files.forEach { file -> file.inputStream().use { it.copyTo(stream) } }
            }
        }
    }
}
