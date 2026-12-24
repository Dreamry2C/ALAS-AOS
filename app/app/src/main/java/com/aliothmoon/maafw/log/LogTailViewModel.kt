package com.aliothmoon.maafw.log

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.aliothmoon.maafw.MaaDispatchers
import com.aliothmoon.maafw.ui.logs.LogLineLevel
import com.aliothmoon.maafw.ui.logs.classifyLogLineLevel
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import timber.log.Timber
import java.io.File

data class LogTailLine(
    val id: Long,
    val text: String,
    val level: LogLineLevel = LogLineLevel.NORMAL,
)

data class LogTailUiState(
    /** 正序存储（oldest-first）：匹配原生 ScrollView + TextView 自上而下的显示与跨行选择复制 */
    val lines: List<LogTailLine> = emptyList(),
    /** false = 已经翻到文件头 */
    val hasMore: Boolean = false,
    val loading: Boolean = true,
    val loadingEarlier: Boolean = false,
    /** 文件不存在或读失败（多半刚被清理掉） */
    val missing: Boolean = false,
    /** 内容版本号：用于区分首次打开直达尾部与向上拼接保持阅读位置 */
    val revision: Int = 0,
    val lastLoadWasPrepend: Boolean = false,
)

/**
 * 尾部加载查看器的会话：打开直读文件尾部一块，往上翻时按需增量加载更早内容
 *
 * 启动器日志与 ALAS 日志 txt/gui.out 共用；按绝对路径加载，路径解析归调用方
 */
class LogTailViewModel : ViewModel() {

    private val _uiState = MutableStateFlow(LogTailUiState())
    val uiState: StateFlow<LogTailUiState> = _uiState.asStateFlow()

    private var path: String? = null
    private var fromOffset: Long = 0L
    private var nextId: Long = 0L
    private var earlierJob: Job? = null

    /** 幂等：重组重放同一个路径不重复读 */
    fun load(filePath: String) {
        if (path == filePath) return
        path = filePath
        earlierJob?.cancel()
        earlierJob = null
        fromOffset = 0L
        nextId = 0L
        _uiState.value = LogTailUiState(loading = true)
        viewModelScope.launch {
            val result = withContext(MaaDispatchers.IO) {
                val file = File(filePath)
                if (!file.isFile) return@withContext null
                runCatching { readNextNonEmptyChunk(file, file.length(), startId = 0L) }
                    .onFailure { Timber.w(it, "读日志失败：%s", filePath) }
                    .getOrNull()
            }
            if (result == null) {
                _uiState.value = LogTailUiState(loading = false, missing = true)
            } else {
                val (parsedLines, offset, hasMore) = result
                fromOffset = offset
                nextId += parsedLines.size
                _uiState.value = LogTailUiState(
                    lines = parsedLines,
                    hasMore = hasMore,
                    loading = false,
                    revision = 1,
                    lastLoadWasPrepend = false,
                )
            }
        }
    }

    fun loadEarlier() {
        val filePath = path ?: return
        if (!_uiState.value.hasMore || earlierJob?.isActive == true) return
        val endOffset = fromOffset
        val startId = nextId
        earlierJob = viewModelScope.launch {
            _uiState.update { it.copy(loadingEarlier = true) }
            val result = withContext(MaaDispatchers.IO) {
                runCatching { readNextNonEmptyChunk(File(filePath), endOffset, startId = startId) }
                    .onFailure { Timber.w(it, "往前读日志失败：%s", filePath) }
                    .getOrNull()
            }
            if (result == null) {
                _uiState.update { it.copy(loadingEarlier = false) }
            } else {
                val (earlier, offset, hasMore) = result
                fromOffset = offset
                nextId += earlier.size
                _uiState.update {
                    it.copy(
                        lines = earlier + it.lines,
                        hasMore = hasMore,
                        loadingEarlier = false,
                        revision = it.revision + 1,
                        lastLoadWasPrepend = true,
                    )
                }
            }
        }
    }

    private fun readNextNonEmptyChunk(
        file: File,
        endExclusive: Long,
        startId: Long,
    ): Triple<List<LogTailLine>, Long, Boolean> {
        var cursor = endExclusive
        while (true) {
            val chunk = LogTailReader.readChunk(file, cursor)
            val lines = LogTailReader.splitChunkLines(chunk.text)
            if (lines.isNotEmpty() || !chunk.hasMore || chunk.fromOffset >= cursor) {
                val parsed = ArrayList<LogTailLine>(lines.size)
                var id = startId
                for (line in lines) {
                    parsed.add(LogTailLine(id++, line, classifyLogLineLevel(line)))
                }
                return Triple(parsed, chunk.fromOffset, chunk.hasMore)
            }
            cursor = chunk.fromOffset
        }
    }
}
