package com.neuroflow.app.domain.ml

import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Privacy-safe, append-only local JSONL logger for Next Up ML decision snapshots.
 * Stores anonymized numeric/categorical features and outcomes (never task titles or notes)
 * so offline training and calibration can benchmark against real usage without leaking PII.
 */
@Singleton
class NextUpDecisionLogStore @Inject constructor(
    @ApplicationContext private val context: Context
) {
    private val lock = Any()
    private val logFile: File
        get() = File(context.filesDir, FILE_NAME)

    suspend fun appendLine(jsonLine: String) = withContext(Dispatchers.IO) {
        if (jsonLine.isBlank()) return@withContext
        synchronized(lock) {
            runCatching {
                val file = logFile
                if (file.exists() && file.length() > MAX_FILE_BYTES) {
                    val lines = file.readLines()
                    val kept = lines.takeLast(MAX_RETAINED_LINES / 2)
                    file.writeText(kept.joinToString("\n", postfix = "\n"))
                }
                file.appendText(jsonLine.trimEnd('\n') + "\n")
            }
        }
    }

    suspend fun getSnapshotCount(): Int = withContext(Dispatchers.IO) {
        synchronized(lock) {
            val file = logFile
            if (!file.exists()) return@withContext 0
            runCatching { file.useLines { seq -> seq.count { it.isNotBlank() } } }.getOrDefault(0)
        }
    }

    suspend fun readAllJsonl(): String = withContext(Dispatchers.IO) {
        synchronized(lock) {
            val file = logFile
            if (!file.exists()) return@withContext ""
            runCatching { file.readText() }.getOrDefault("")
        }
    }

    suspend fun clear() = withContext(Dispatchers.IO) {
        synchronized(lock) {
            runCatching {
                if (logFile.exists()) logFile.delete()
            }
        }
    }

    companion object {
        private const val FILE_NAME = "next_up_decision_logs.jsonl"
        private const val MAX_FILE_BYTES = 1_500_000L
        private const val MAX_RETAINED_LINES = 4_000
    }
}
