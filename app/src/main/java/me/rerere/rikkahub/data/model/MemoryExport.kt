package me.rerere.rikkahub.data.model

import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.nio.charset.CharacterCodingException
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter

const val MEMORY_EXPORT_VERSION = 1
const val MAX_MEMORY_EXPORT_BYTES = 64 * 1024 * 1024
const val MAX_MEMORY_EXPORT_ENTRIES = 1000
const val MAX_MEMORY_EXPORT_MB = MAX_MEMORY_EXPORT_BYTES / (1024 * 1024)

class MemoryExportTooLargeException(val limitBytes: Int) :
    IllegalArgumentException("Memory export is too large (limit $limitBytes bytes)")

class MemoryExportFormatException(message: String, cause: Throwable? = null) :
    IllegalArgumentException(message, cause)

/** 记忆导出文件的内容，只在本软件内使用 */
@Serializable
data class MemoryExportData(
    val version: Int = MEMORY_EXPORT_VERSION,
    val exportedAt: Long = 0,
    val files: List<MemoryExportEntry> = emptyList(),
)

@Serializable
data class MemoryExportEntry(
    val path: String,
    val content: String,
    val updatedAt: Long = 0,
)

data class MemoryImportResult(
    val added: Int,
    val updated: Int,
    val unchanged: Int,
    val skipped: Int,
)

private val memoryExportJson = Json {
    ignoreUnknownKeys = true
    encodeDefaults = true
    prettyPrint = true
}

fun MemoryExportData.toJson(): String {
    validateMemoryExport(this)
    val json = memoryExportJson.encodeToString(MemoryExportData.serializer(), this)
    if (json.toByteArray().size > MAX_MEMORY_EXPORT_BYTES) {
        throw MemoryExportTooLargeException(MAX_MEMORY_EXPORT_BYTES)
    }
    return json
}

fun parseMemoryExport(json: String): MemoryExportData {
    if (json.toByteArray().size > MAX_MEMORY_EXPORT_BYTES) {
        throw MemoryExportTooLargeException(MAX_MEMORY_EXPORT_BYTES)
    }
    return decodeMemoryExport(json)
}

/** 从输入流读取导出文件，超过大小上限时立即拒绝，不把整个超大文件读入内存。 */
fun parseMemoryExport(input: InputStream): MemoryExportData {
    val output = ByteArrayOutputStream()
    val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
    while (true) {
        val remaining = MAX_MEMORY_EXPORT_BYTES - output.size()
        val count = input.read(buffer, 0, minOf(buffer.size, remaining + 1))
        if (count < 0) break
        if (count > remaining) throw MemoryExportTooLargeException(MAX_MEMORY_EXPORT_BYTES)
        output.write(buffer, 0, count)
    }
    val json = try {
        output.toByteArray().decodeToString(throwOnInvalidSequence = true)
    } catch (e: CharacterCodingException) {
        throw MemoryExportFormatException("Memory export is not valid UTF-8", e)
    }
    return decodeMemoryExport(json)
}

private fun decodeMemoryExport(json: String): MemoryExportData {
    val data = try {
        memoryExportJson.decodeFromString(MemoryExportData.serializer(), json)
    } catch (e: SerializationException) {
        throw MemoryExportFormatException("Invalid memory export JSON", e)
    } catch (e: IllegalArgumentException) {
        throw MemoryExportFormatException("Invalid memory export JSON", e)
    }
    try {
        validateMemoryExport(data)
    } catch (e: IllegalArgumentException) {
        throw MemoryExportFormatException(e.message ?: "Invalid memory export", e)
    }
    return data
}

internal fun validateMemoryExport(data: MemoryExportData) {
    require(data.version == MEMORY_EXPORT_VERSION) { "Unsupported memory export version: ${data.version}" }
    require(data.files.size <= MAX_MEMORY_EXPORT_ENTRIES) {
        "Too many entries in memory export (${data.files.size}, limit $MAX_MEMORY_EXPORT_ENTRIES)"
    }
}

/** 给系统的默认导出名：短、包含记忆归属，例如“记忆-全局-1226-2054.json”。 */
fun memoryExportFileName(
    assistantName: String,
    useGlobalMemory: Boolean,
    now: LocalDateTime = LocalDateTime.now(),
): String {
    val scope = if (useGlobalMemory) {
        "全局"
    } else {
        assistantName
            .filter { it.isLetterOrDigit() || it == '-' || it == '_' }
            .take(8)
            .ifBlank { "助手" }
    }
    val stamp = now.format(DateTimeFormatter.ofPattern("MMdd-HHmm"))
    return "记忆-$scope-$stamp.json"
}
