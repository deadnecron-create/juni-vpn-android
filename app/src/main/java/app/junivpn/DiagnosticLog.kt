package app.junivpn

import android.content.Context
import android.content.Intent
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

internal object DiagnosticLog {
    private const val FILE_NAME = "diagnostic.log"
    private const val MAX_BYTES = 256 * 1024
    const val ACTION_UPDATED = "app.junivpn.action.LOG_UPDATED"

    @Synchronized
    fun append(context: Context, stage: String, message: String, error: Throwable? = null) {
        val enabled = context.getSharedPreferences("juni_preferences", Context.MODE_PRIVATE)
            .getBoolean("diagnostic_logs_enabled", false)
        if (!enabled) return
        val timestamp = SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", Locale.US).format(Date())
        val entry = buildString {
            append(timestamp).append(" [").append(stage).append("] ").append(sanitize(message))
            if (error != null) {
                append("\n").append(error.javaClass.name).append(": ").append(sanitize(error.message ?: ""))
                error.stackTrace.take(30).forEach { append("\n  at ").append(it) }
                var cause = error.cause
                var depth = 0
                while (cause != null && depth < 5) {
                    append("\nCaused by: ").append(cause.javaClass.name)
                        .append(": ").append(sanitize(cause.message ?: ""))
                    cause.stackTrace.take(15).forEach { append("\n  at ").append(it) }
                    cause = cause.cause
                    depth++
                }
            }
            append("\n")
        }
        runCatching {
            val file = File(context.filesDir, FILE_NAME)
            file.appendText(entry)
            if (file.length() > MAX_BYTES) {
                val tail = file.readText().takeLast(MAX_BYTES / 2)
                file.writeText("[Лог усечён: оставлена последняя часть]\n$tail")
            }
            context.sendBroadcast(Intent(ACTION_UPDATED).setPackage(context.packageName))
        }
    }

    @Synchronized
    fun clear(context: Context) {
        runCatching { File(context.filesDir, FILE_NAME).delete() }
        context.sendBroadcast(Intent(ACTION_UPDATED).setPackage(context.packageName))
    }

    @Synchronized
    fun read(context: Context): String =
        runCatching { File(context.filesDir, FILE_NAME).takeIf { it.exists() }?.readText().orEmpty() }
            .getOrDefault("Не удалось прочитать диагностический лог")

    private fun sanitize(value: String): String = value
        .replace(Regex("""(?i)("(?:id|password|token|secret|privateKey)"\s*:\s*")[^"]+"""), "$1[REDACTED]")
        .replace(Regex("""\b[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[1-8][0-9a-fA-F]{3}-[89abAB][0-9a-fA-F]{3}-[0-9a-fA-F]{12}\b"""), "[UUID]")
}
