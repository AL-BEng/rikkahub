package me.rerere.rikkahub.data.repository

import kotlinx.coroutines.runBlocking
import me.rerere.rikkahub.data.db.entity.MemoryFileEntity
import me.rerere.rikkahub.data.model.MAX_MEMORY_EXPORT_BYTES
import me.rerere.rikkahub.data.model.MAX_MEMORY_EXPORT_ENTRIES
import me.rerere.rikkahub.data.model.MemoryExportData
import me.rerere.rikkahub.data.model.MemoryExportEntry
import me.rerere.rikkahub.data.model.MemoryExportFormatException
import me.rerere.rikkahub.data.model.MemoryExportTooLargeException
import me.rerere.rikkahub.data.model.MemoryFile
import me.rerere.rikkahub.data.model.MemoryImportResult
import me.rerere.rikkahub.data.model.memoryExportFileName
import me.rerere.rikkahub.data.model.parseMemoryExport
import me.rerere.rikkahub.data.model.toJson
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.InputStream
import java.time.LocalDateTime

class MemoryTransferTest {
    private val dao = FakeMemoryDAO()
    private val repository = MemoryRepository(dao)

    @Test
    fun `exported memories import into another assistant`() = runBlocking {
        dao.upsertFiles(
            listOf(
                MemoryFileEntity("old", "/profile.md", "# Profile\n- likes tea", 100),
                MemoryFileEntity("old", "/topics/work.md", "works on X", 200),
            )
        )
        val json = repository.exportMemories("old").toJson()

        val result = repository.importMemories("new", parseMemoryExport(json))

        assertEquals(2, result.added)
        assertEquals(0, result.updated)
        assertEquals(0, result.skipped)
        val files = repository.getFiles("new")
        assertEquals(listOf("/profile.md", "/topics/work.md"), files.map { it.path })
        assertEquals("# Profile\n- likes tea", files[0].content)
        assertEquals(100L, files[0].updatedAt)
        assertEquals(200L, files[1].updatedAt)
    }

    @Test
    fun `import merges into existing memories and keeps other files`() = runBlocking {
        repository.writeFile("a", "/profile.md", "old profile")
        repository.writeFile("a", "/keep.md", "keep me")
        val data = MemoryExportData(
            files = listOf(
                MemoryExportEntry("/profile.md", "new profile", 1),
                MemoryExportEntry("/keep.md", "keep me", 2),
                MemoryExportEntry("/added.md", "added", 3),
            )
        )

        val result = repository.importMemories("a", data)

        assertEquals(1, result.added)
        assertEquals(1, result.updated)
        assertEquals(1, result.unchanged)
        assertEquals(0, result.skipped)
        assertEquals("new profile", repository.getFile("a", "/profile.md")?.content)
        assertEquals("keep me", repository.getFile("a", "/keep.md")?.content)
        assertEquals("added", repository.getFile("a", "/added.md")?.content)
    }

    @Test
    fun `import skips invalid duplicates and oversized entries`() = runBlocking {
        val big = "x".repeat(MemoryFile.MAX_BYTES + 1)
        val data = MemoryExportData(
            files = listOf(
                MemoryExportEntry("../bad.md", "bad"),
                MemoryExportEntry("/ok.md", "first"),
                MemoryExportEntry("ok.md", "duplicate"),
                MemoryExportEntry("/big.md", big),
            )
        )

        val result = repository.importMemories("a", data)

        assertEquals(1, result.added)
        assertEquals(3, result.skipped)
        assertEquals("first", repository.getFile("a", "/ok.md")?.content)
    }

    @Test
    fun `preview reports the merge plan without writing anything`() = runBlocking {
        repository.writeFile("a", "/keep.md", "keep")
        repository.writeFile("a", "/same.md", "same")
        repository.writeFile("a", "/change.md", "before")
        val data = MemoryExportData(
            files = listOf(
                MemoryExportEntry("/same.md", "same", 1),
                MemoryExportEntry("/change.md", "after", 2),
                MemoryExportEntry("/new.md", "new", 3),
                MemoryExportEntry("../bad.md", "bad", 4),
            )
        )

        val preview = repository.previewImport("a", data)

        assertEquals(MemoryImportResult(added = 1, updated = 1, unchanged = 1, skipped = 1), preview)
        assertEquals("before", repository.getFile("a", "/change.md")?.content)
        assertEquals(null, repository.getFile("a", "/new.md"))
        assertEquals(preview, repository.importMemories("a", data))
        assertEquals("after", repository.getFile("a", "/change.md")?.content)
        assertEquals("new", repository.getFile("a", "/new.md")?.content)
        assertEquals("keep", repository.getFile("a", "/keep.md")?.content)
    }

    @Test
    fun `global memory can be exported and imported without touching other stores`() = runBlocking {
        val globalId = MemoryRepository.GLOBAL_MEMORY_ID
        repository.writeFile(globalId, "/shared.md", "old")
        repository.writeFile("other", "/other.md", "keep")
        val exported = parseMemoryExport(repository.exportMemories(globalId).toJson())

        assertEquals(
            MemoryImportResult(added = 0, updated = 0, unchanged = 1, skipped = 0),
            repository.previewImport(globalId, exported)
        )
        repository.writeFile(globalId, "/shared.md", "newer")

        val result = repository.importMemories(globalId, exported)

        assertEquals(MemoryImportResult(added = 0, updated = 1, unchanged = 0, skipped = 0), result)
        assertEquals("old", repository.getFile(globalId, "/shared.md")?.content)
        assertEquals("keep", repository.getFile("other", "/other.md")?.content)
    }

    @Test
    fun `json round trip preserves unicode content and metadata`() {
        val original = MemoryExportData(
            exportedAt = 123456789,
            files = listOf(
                MemoryExportEntry("/笔记/计划.md", "# 计划\n\n- 喝茶 🍵\r\n- 读书\n", 987654321),
            ),
        )

        val restored = parseMemoryExport(original.toJson())

        assertEquals(original, restored)
        assertEquals(original, parseMemoryExport(ByteArrayInputStream(original.toJson().toByteArray(Charsets.UTF_8))))
    }

    @Test
    fun `export filename is short and identifies the memory scope`() {
        val now = LocalDateTime.of(2026, 12, 26, 20, 54, 33)

        assertEquals("记忆-全局-1226-2054.json", memoryExportFileName("任意助手", useGlobalMemory = true, now = now))
        assertEquals(
            "记忆-默认助手-1226-2054.json",
            memoryExportFileName("默认 助手🌸", useGlobalMemory = false, now = now),
        )
        assertEquals("记忆-助手-1226-2054.json", memoryExportFileName("   ", useGlobalMemory = false, now = now))
        assertEquals("记忆-ABCDEFGH-1226-2054.json", memoryExportFileName("ABCDEFGHIJK", false, now))
    }

    @Test
    fun `import rejects oversized files and excessive entry counts`() = runBlocking {
        val tooMany = MemoryExportData(
            files = List(MAX_MEMORY_EXPORT_ENTRIES + 1) { index ->
                MemoryExportEntry("/entry-$index.md", "content")
            },
        )

        assertTrue(runCatching { tooMany.toJson() }.isFailure)
        assertTrue(runCatching { repository.previewImport("a", tooMany) }.isFailure)
        assertTrue(runCatching { repository.importMemories("a", tooMany) }.isFailure)
        assertTrue(repository.getFiles("a").isEmpty())

        val oversized = object : InputStream() {
            private var remaining = MAX_MEMORY_EXPORT_BYTES + 1

            override fun read(): Int {
                if (remaining <= 0) return -1
                remaining--
                return ' '.code
            }

            override fun read(target: ByteArray, offset: Int, length: Int): Int {
                if (remaining <= 0) return -1
                val count = minOf(length, remaining)
                target.fill(' '.code.toByte(), offset, offset + count)
                remaining -= count
                return count
            }
        }
        assertTrue(runCatching { parseMemoryExport(oversized) }.exceptionOrNull() is MemoryExportTooLargeException)
    }

    @Test
    fun `rejects unsupported version and invalid json`() = runBlocking {
        val error = runCatching {
            repository.importMemories("a", MemoryExportData(version = 99))
        }.exceptionOrNull()
        assertTrue(error is IllegalArgumentException)
        assertTrue(runCatching { parseMemoryExport("not json") }.exceptionOrNull() is MemoryExportFormatException)
    }
}
