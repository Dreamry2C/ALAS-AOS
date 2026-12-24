package com.aliothmoon.maafw.log

import java.io.File
import java.io.RandomAccessFile

enum class GuiOutMaintenanceResult {
    UNCHANGED,
    DELETED_STALE,
    TRUNCATED_SIZE,
}

/**
 * Pure JVM helpers for bounding diagnostic log files before proot starts.
 */
object LogFileMaintenance {
    const val DEFAULT_GUI_OUT_MAX_BYTES: Long = 2L * 1024 * 1024
    const val DEFAULT_GUI_OUT_KEEP_BYTES: Long = 1L * 1024 * 1024
    const val DEFAULT_GUI_OUT_STALE_MS: Long = 7L * 24 * 60 * 60 * 1000

    /**
     * Truncates [file] in place to at most ~[keepBytes] of trailing content aligned
     * on the first newline after the cut point (avoiding split lines / UTF-8 chars).
     */
    fun truncateTail(file: File, keepBytes: Long, markerLine: String): Boolean {
        if (!file.isFile || keepBytes <= 0L) return false
        val length = file.length()
        if (length <= keepBytes) return false

        RandomAccessFile(file, "rw").use { raf ->
            val readLen = keepBytes.coerceAtMost(length).toInt()
            val tail = ByteArray(readLen)
            raf.seek(length - readLen)
            raf.readFully(tail)
            val firstNewline = tail.indexOf('\n'.code.toByte())
            val body = if (firstNewline in 0 until tail.size - 1) {
                tail.copyOfRange(firstNewline + 1, tail.size)
            } else {
                tail
            }
            val markerBytes = markerLine.toByteArray(Charsets.UTF_8)
            raf.setLength(0)
            raf.write(markerBytes)
            raf.write(body)
        }
        return true
    }

    /**
     * Maintains `gui.out`:
     * - When [autoCleanLogs] is true and mtime is at least [staleMs] old, deletes the file.
     * - Otherwise (or if deletion fails), truncates to ~[keepBytes] whenever size exceeds [maxBytes].
     */
    fun maintainGuiOut(
        file: File,
        nowMs: Long,
        autoCleanLogs: Boolean,
        maxBytes: Long = DEFAULT_GUI_OUT_MAX_BYTES,
        keepBytes: Long = DEFAULT_GUI_OUT_KEEP_BYTES,
        staleMs: Long = DEFAULT_GUI_OUT_STALE_MS,
        markerLine: String = "[host] TRUNCATED gui.out exceeded ${maxBytes / 1024 / 1024}MB, kept tail ${keepBytes / 1024 / 1024}MB\n",
    ): GuiOutMaintenanceResult {
        if (!file.isFile) return GuiOutMaintenanceResult.UNCHANGED
        if (autoCleanLogs && nowMs - file.lastModified() >= staleMs) {
            if (file.delete()) return GuiOutMaintenanceResult.DELETED_STALE
        }
        if (file.length() > maxBytes && truncateTail(file, keepBytes, markerLine)) {
            return GuiOutMaintenanceResult.TRUNCATED_SIZE
        }
        return GuiOutMaintenanceResult.UNCHANGED
    }
}
