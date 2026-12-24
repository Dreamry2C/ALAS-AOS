package com.aliothmoon.maafw.log

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

class LogTailReaderTest {

    private fun withTempFile(name: String, content: String, test: (File) -> Unit) {
        val dir = Files.createTempDirectory(
            File(requireNotNull(System.getProperty("java.io.tmpdir"))).toPath(),
            "log-tail-test-",
        ).toFile()
        try {
            val file = File(dir, name)
            file.writeText(content, Charsets.UTF_8)
            test(file)
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun `multi-chunk round-trip preserves every utf8 line without loss or duplicates`() {
        val expected = (1..500).map { idx -> "第${idx}行 日志内容 中文测试 value=${idx * 7}" }
        val content = expected.joinToString("\n") + "\n"
        withTempFile("big.log", content) { file ->
            val collectedNewestFirst = mutableListOf<String>()
            var end = file.length()
            var hasMore = true
            var pages = 0
            while (hasMore) {
                val chunk = LogTailReader.readChunk(file, end, chunkBytes = 256)
                pages++
                val lines = LogTailReader.splitChunkLines(chunk.text)
                collectedNewestFirst.addAll(lines.asReversed())
                assertTrue("offset must make forward progress", chunk.fromOffset < end)
                end = chunk.fromOffset
                hasMore = chunk.hasMore
            }
            assertTrue("expected multiple pages, got $pages", pages > 10)
            assertEquals(expected, collectedNewestFirst.asReversed())
        }
    }

    @Test
    fun `single overlong line terminates cleanly without looping`() {
        val longLine = "中文长行".repeat(200)
        withTempFile("long.log", "$longLine\n") { file ->
            var end = file.length()
            var hasMore = true
            var pages = 0
            val parts = mutableListOf<String>()
            while (hasMore) {
                val chunk = LogTailReader.readChunk(file, end, chunkBytes = 128)
                pages++
                parts.add(chunk.text)
                assertTrue(chunk.fromOffset < end)
                end = chunk.fromOffset
                hasMore = chunk.hasMore
            }
            assertTrue(pages > 1)
            assertFalse(hasMore)
            assertTrue(parts.isNotEmpty())
        }
    }

    @Test
    fun `empty and small files return single complete chunk`() {
        withTempFile("empty.log", "") { file ->
            val chunk = LogTailReader.readTail(file)
            assertEquals("", chunk.text)
            assertEquals(0L, chunk.fromOffset)
            assertFalse(chunk.hasMore)
            assertEquals(emptyList<String>(), LogTailReader.splitChunkLines(chunk.text))
        }
        withTempFile("small.log", "line1\nline2\n") { file ->
            val chunk = LogTailReader.readTail(file)
            assertEquals(0L, chunk.fromOffset)
            assertFalse(chunk.hasMore)
            assertEquals(listOf("line1", "line2"), LogTailReader.splitChunkLines(chunk.text))
        }
    }

    @Test
    fun `splitChunkLines wraps overlong single lines to keep layout bounded`() {
        val overlong = "a".repeat(2_500)
        val lines = LogTailReader.splitChunkLines("head\n$overlong\ntail\n")
        assertEquals(5, lines.size)
        assertEquals("head", lines[0])
        assertEquals(1_000, lines[1].length)
        assertEquals(1_000, lines[2].length)
        assertEquals(500, lines[3].length)
        assertEquals("tail", lines[4])
    }
}
