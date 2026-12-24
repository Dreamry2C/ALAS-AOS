package com.aliothmoon.maafw.log

import java.io.File
import java.io.RandomAccessFile

/**
 * 日志查看器的尾部加载读取：只读文件末尾一块，往上翻时再按块往前读
 *
 * 整份读入的隐患：session.log / gui.out 无上限，大文件全进内存既卡顿又易 OOM；
 * 看日志绝大多数时候只看尾部，小块定长读取把首屏耗时和内存钉死
 */
object LogTailReader {

    /** 每次读取的窗口（16 KiB）：首屏秒开，往上滑再增量加载 */
    const val CHUNK_BYTES = 16 * 1024

    /** 单行超长保护阈值，避免压缩长行阻塞 StaticLayout 排版 */
    const val MAX_LINE_CHARS = 1000

    data class Chunk(
        val text: String,
        /** 本块实际起始的文件偏移（已对齐行首）；再往前翻时以此为终点 */
        val fromOffset: Long,
        /** false = 已经读到文件头 */
        val hasMore: Boolean,
    )

    fun readTail(file: File, chunkBytes: Int = CHUNK_BYTES): Chunk =
        readChunk(file, file.length(), chunkBytes)

    /** 读 [endExclusive) 之前最多 [chunkBytes] 字节；切口对齐行首并保证 UTF-8 边界完整 */
    fun readChunk(file: File, endExclusive: Long, chunkBytes: Int = CHUNK_BYTES): Chunk =
        RandomAccessFile(file, "r").use { raf ->
            val end = minOf(endExclusive, raf.length()).coerceAtLeast(0L)
            if (end == 0L) return Chunk(text = "", fromOffset = 0L, hasMore = false)

            val start = maxOf(0L, end - chunkBytes)
            val bytes = ByteArray((end - start).toInt())
            raf.seek(start)
            raf.readFully(bytes)

            val body: ByteArray
            val actualFrom: Long
            if (start > 0L) {
                val newline = bytes.indexOf('\n'.code.toByte())
                if (newline in 0 until bytes.size - 1) {
                    val bodyStart = newline + 1
                    body = bytes.copyOfRange(bodyStart, bytes.size)
                    actualFrom = start + bodyStart
                } else {
                    // 单行超过整个读取窗口时跳过最多 3 个 UTF-8 续字节，避免截断多字节字符
                    var skip = 0
                    while (skip < 3 && skip < bytes.size - 1 && (bytes[skip].toInt() and 0xC0) == 0x80) {
                        skip++
                    }
                    body = if (skip > 0) bytes.copyOfRange(skip, bytes.size) else bytes
                    actualFrom = start + skip
                }
            } else {
                body = bytes
                actualFrom = 0L
            }
            Chunk(
                text = String(body, Charsets.UTF_8),
                fromOffset = actualFrom,
                hasMore = actualFrom > 0L,
            )
        }

    fun splitChunkLines(text: String, maxLineChars: Int = MAX_LINE_CHARS): List<String> {
        if (text.isEmpty()) return emptyList()
        val trimmed = text.removeSuffix("\n").removeSuffix("\r")
        val rawLines = trimmed.split('\n')
        if (maxLineChars <= 0) return rawLines.map { it.removeSuffix("\r") }
        val result = ArrayList<String>(rawLines.size)
        for (raw in rawLines) {
            val line = raw.removeSuffix("\r")
            if (line.length <= maxLineChars) {
                result.add(line)
            } else {
                var idx = 0
                while (idx < line.length) {
                    val end = minOf(idx + maxLineChars, line.length)
                    result.add(line.substring(idx, end))
                    idx = end
                }
            }
        }
        return result
    }
}
