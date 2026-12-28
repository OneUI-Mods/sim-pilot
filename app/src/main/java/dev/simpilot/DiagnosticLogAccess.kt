package dev.simpilot

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.time.OffsetDateTime
import java.time.format.DateTimeFormatter
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.json.JSONObject

data class DiagnosticLogEntry(
    val id: String,
    val timestamp: String,
    val level: String,
    val event: String,
    val message: String,
    val summary: String,
    val raw: String,
)

data class DiagnosticLogSnapshot(
    val entries: List<DiagnosticLogEntry>,
    val fileCount: Int,
    val totalBytes: Long,
)

data class DiagnosticExportResult(val fileCount: Int, val totalBytes: Long)

object DiagnosticLogAccess {
    private const val CURRENT_FILE = "sim-pilot-current.jsonl"
    private const val MAX_RECENT_BYTES = 2 * 1024 * 1024
    private val allowedName =
        Regex("sim-pilot-(?:current)\\.jsonl|sim-pilot\\.[1-9][0-9]*\\.jsonl(?:\\.gz)?")

    fun load(context: Context, maxEntries: Int = 160): Result<DiagnosticLogSnapshot> =
        retryLogRead {
            val files = files(context)
            val current = files.firstOrNull { it.name == CURRENT_FILE }
            val entries =
                current
                    ?.let { readRecent(it, maxEntries) { raw -> parseEntry(context, raw) } }
                    .orEmpty()
            DiagnosticLogSnapshot(entries, files.size, files.sumOf(File::length))
        }

    fun exportZip(context: Context, uri: Uri): Result<DiagnosticExportResult> = runCatching {
        val files = files(context)
        var exportedBytes = 0L
        context.contentResolver.openOutputStream(uri, "w").use { rawOutput ->
            checkNotNull(rawOutput) { context.getString(R.string.logs_open_error) }
            ZipOutputStream(rawOutput.buffered()).use { zip ->
                zip.putNextEntry(ZipEntry("SIM-Pilot-diagnostics/README.txt"))
                zip.write(
                    buildString {
                        appendLine(context.getString(R.string.logs_archive))
                        appendLine(
                            context.getString(
                                R.string.logs_exported_at,
                                OffsetDateTime.now().format(DateTimeFormatter.ISO_OFFSET_DATE_TIME),
                            ),
                        )
                        appendLine(context.getString(R.string.logs_app, BuildConfig.VERSION_NAME))
                        appendLine(
                            context.getString(R.string.logs_model, Build.MANUFACTURER, Build.MODEL),
                        )
                        appendLine(context.getString(R.string.logs_android, Build.VERSION.RELEASE))
                        appendLine(context.getString(R.string.logs_files, files.size))
                        appendLine(context.getString(R.string.logs_privacy))
                    }
                        .toByteArray(),
                )
                zip.closeEntry()
                files.forEach { file ->
                    zip.putNextEntry(ZipEntry("SIM-Pilot-diagnostics/${file.name}"))
                    file.inputStream().buffered().use { input ->
                        exportedBytes += input.copyTo(zip)
                    }
                    zip.closeEntry()
                }
            }
        }
        DiagnosticExportResult(files.size, exportedBytes)
    }

    fun files(context: Context): List<File> =
        DiagnosticLog.directory(context)
            .listFiles()
            .orEmpty()
            .filter { it.isFile && allowedName.matches(it.name) }
            .sortedWith(
                compareBy<File> { if (it.name == CURRENT_FILE) 0 else 1 }.thenBy { it.name },
            )

    fun file(context: Context, name: String): File? {
        if (!allowedName.matches(name)) return null
        return File(DiagnosticLog.directory(context), name).takeIf(File::isFile)
    }

    /** 末尾からブロック単位で読み、必要な有効行がそろったら打ち切る。 */
    internal fun <T : Any> readRecent(file: File, maxEntries: Int, parse: (String) -> T?): List<T> {
        if (maxEntries <= 0) return emptyList()
        return RandomAccessFile(file, "r").use { input ->
            val entries = mutableListOf<T>()
            val block = ByteArray(DEFAULT_BUFFER_SIZE)
            val reversed = ByteArrayOutputStream()
            var cursor = input.length()
            val start = (cursor - MAX_RECENT_BYTES).coerceAtLeast(0L)
            fun consumeLine() {
                if (reversed.size() == 0) return
                val bytes = reversed.toByteArray()
                reversed.reset()
                bytes.reverse()
                val line = bytes.toString(Charsets.UTF_8).trimEnd('\r')
                if (line.isNotBlank()) parse(line)?.let(entries::add)
            }
            while (cursor > start && entries.size < maxEntries) {
                val length = minOf(block.size.toLong(), cursor - start).toInt()
                cursor -= length
                input.seek(cursor)
                input.readFully(block, 0, length)
                for (index in length - 1 downTo 0) {
                    if (block[index] == '\n'.code.toByte()) {
                        consumeLine()
                        if (entries.size == maxEntries) break
                    } else reversed.write(block[index].toInt())
                }
            }
            if (cursor == 0L && entries.size < maxEntries) consumeLine()
            entries
        }
    }

    private fun parseEntry(context: Context, raw: String): DiagnosticLogEntry? = runCatching {
        val root = JSONObject(raw)
        val timestamp = root.optString("timestamp")
        val event = root.optString("event", "unknown")
        val fields = root.optJSONObject("fields") ?: JSONObject()
        DiagnosticLogEntry(
            id = "$timestamp:$event:${raw.hashCode()}",
            timestamp = timestamp.replace('T', ' ').substringBeforeLast('+'),
            level = root.optString("level", "INFO"),
            event = event,
            message = root.optString("message"),
            summary = summary(context, fields),
            raw = raw,
        )
    }
        .getOrNull()

    private fun summary(context: Context, fields: JSONObject): String {
        val radio = fields.optJSONObject("radioDetails")
        val parts = buildList {
            addValue(context.getString(R.string.summary_sim), fields.value("name"))
            addValue(context.getString(R.string.summary_subscription), fields.value("subId"))
            addValue(
                context.getString(R.string.summary_technology),
                radio?.value("technology") ?: fields.value("radioTechnology"),
            )
            addValue(
                context.getString(R.string.summary_dbm),
                radio?.value("referenceDbm")
                    ?: fields.value("dbm")
                    ?: fields.value("radioReferenceDbm"),
            )
            addValue(
                context.getString(R.string.summary_rsrq),
                radio?.value("rsrqDb") ?: fields.value("rsrqDb") ?: fields.value("radioRsrqDb"),
            )
            addValue(
                context.getString(R.string.summary_sinr),
                radio?.value("sinrDb") ?: fields.value("sinrDb") ?: fields.value("radioSinrDb"),
            )
            addValue(
                context.getString(R.string.summary_cqi),
                radio?.value("cqi") ?: fields.value("radioCqi"),
            )
            addValue(
                context.getString(R.string.radio_bandwidth),
                radio?.value("bandwidthKhz") ?: fields.value("radioBandwidthKhz"),
            )
            addValue(
                context.getString(R.string.summary_cells),
                radio?.optJSONArray("cells")?.length(),
            )
            addValue(context.getString(R.string.summary_latency), fields.value("latencyMs"))
            addValue(context.getString(R.string.summary_speed), fields.value("speedKbps"))
            addValue(
                context.getString(R.string.summary_score),
                fields.value("score") ?: fields.value("qualityScore"),
            )
            addValue(
                context.getString(R.string.summary_verdict),
                when (val verdict = fields.value("verdict") ?: fields.value("decision")) {
                    "good" -> context.getString(R.string.summary_good)
                    "degraded" -> context.getString(R.string.summary_degraded)
                    "bad" -> context.getString(R.string.summary_bad)
                    "inconclusive" -> context.getString(R.string.summary_inconclusive)
                    else -> verdict
                },
            )
            addValue(
                context.getString(R.string.summary_reason),
                when (val reason = fields.value("reason")) {
                    "quality_recovery" -> context.getString(R.string.summary_quality_recovery)
                    "quota_balance" -> context.getString(R.string.summary_quota_balance)
                    "ui_opened" -> context.getString(R.string.log_activity_opened)
                    "config_changed" -> context.getString(R.string.log_config_changed)
                    "data_plans_changed" -> context.getString(R.string.log_plans_changed)
                    "ui_quality_test" -> context.getString(R.string.summary_manual_test)
                    "unspecified" -> context.getString(R.string.summary_unspecified)
                    "system:${Intent.ACTION_BOOT_COMPLETED}",
                    "system:${Intent.ACTION_LOCKED_BOOT_COMPLETED}",
                    "system:${Intent.ACTION_MY_PACKAGE_REPLACED}" ->
                        context.getString(R.string.log_system_event)
                    else -> reason
                },
            )
        }
        return parts.joinToString(" · ")
    }

    private fun JSONObject.value(key: String): Any? =
        if (has(key) && !isNull(key)) get(key) else null

    private fun MutableList<String>.addValue(label: String, value: Any?) {
        if (value != null && value.toString().isNotBlank()) add("$label $value")
    }
}

/** ローテーションと重なった場合は、一覧の取得から一度だけやり直す。 */
internal fun <T> retryLogRead(read: () -> T): Result<T> = runCatching {
    try {
        read()
    } catch (_: IOException) {
        read()
    }
}
