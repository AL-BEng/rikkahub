package me.rerere.rikkahub.data.model

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.ByteArrayOutputStream
import java.io.InputStream

const val MEMORY_EXPORT_VERSION = 1
const val MAX_MEMORY_EXPORT_BYTES = 16 * 1024 * 1024
const val MAX_MEMORY_EXPORT_ENTRIES = 1000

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
    return memoryExportJson.encodeToString(MemoryExportData.serializer(), this)
}

fun parseMemoryExport(json: String): MemoryExportData {
    require(json.toByteArray().size <= MAX_MEMORY_EXPORT_BYTES) { "Memory export is too large" }
    val data = memoryExportJson.decodeFromString(MemoryExportData.serializer(), json)
    validateMemoryExport(data)
    return data
}

/** 从输入流读取导出文件，超过大小上限时立即拒绝，不把整个超大文件读入内存。 */
fun parseMemoryExport(input: InputStream): MemoryExportData {
    val output = ByteArrayOutputStream()
    val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
    while (true) {
        val remaining = MAX_MEMORY_EXPORT_BYTES - output.size()
        val count = input.read(buffer, 0, minOf(buffer.size, remaining + 1))
        if (count < 0) break
        require(count <= remaining) { "Memory export is too large" }
        output.write(buffer, 0, count)
    }
    return parseMemoryExport(output.toByteArray().decodeToString(throwOnInvalidSequence = true))
}

internal fun validateMemoryExport(data: MemoryExportData) {
    require(data.version == MEMORY_EXPORT_VERSION) { "Unsupported memory export version: ${data.version}" }
    require(data.files.size <= MAX_MEMORY_EXPORT_ENTRIES) {
        "Too many entries in memory export (${data.files.size}, limit $MAX_MEMORY_EXPORT_ENTRIES)"
    }
}
