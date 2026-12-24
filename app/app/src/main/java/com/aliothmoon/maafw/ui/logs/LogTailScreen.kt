package com.aliothmoon.maafw.ui.logs

import android.graphics.Typeface
import android.os.Build
import android.text.Layout
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.aliothmoon.maafw.MaaDispatchers
import com.aliothmoon.maafw.R
import com.aliothmoon.maafw.log.LogTailLine
import com.aliothmoon.maafw.log.LogTailViewModel
import com.aliothmoon.maafw.theme.MaaDesignTokens
import com.aliothmoon.maafw.theme.MaaTheme
import kotlinx.coroutines.withContext
import org.koin.androidx.compose.koinViewModel
import java.io.File

/**
 * 尾部加载日志查看器（带顶栏的整页）：启动器日志与 ALAS 日志 txt/gui.out 共用
 *
 * [file] 为 null（路径解析失败/已不存在）直接显示缺失态
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LogTailScreen(
    title: String,
    file: File?,
    onBack: () -> Unit,
) {
    Scaffold(
        modifier = Modifier.fillMaxSize(),
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            TopAppBar(
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.background,
                ),
                title = { Text(title) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = stringResource(R.string.common_back),
                        )
                    }
                },
            )
        },
    ) { padding ->
        if (file == null) {
            LogTailMessage(
                textRes = R.string.log_tail_missing,
                modifier = Modifier
                    .fillMaxSize()
                    .padding(padding),
            )
        } else {
            LogTailContent(
                file = file,
                modifier = Modifier
                    .fillMaxSize()
                    .padding(padding),
            )
        }
    }
}

/**
 * 查看器正文（无顶栏）：原生 ScrollView + 可选复制 TextView
 *
 * - 关闭边缘拉伸（OVER_SCROLL_NEVER），避免滑到最底端后紧接着回滑被回弹状态吞掉
 * - 原生支持长按选词、拖动手柄、全选与复制
 * - 默认直达文件尾部；向上滑近顶部时按 16 KiB 增量前置加载，并用 OnPreDrawListener 保持阅读位置不跳动
 */
@Composable
fun LogTailContent(
    file: File,
    modifier: Modifier = Modifier,
    viewModel: LogTailViewModel = koinViewModel(),
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    LaunchedEffect(file) { viewModel.load(file.absolutePath) }

    when {
        state.loading -> LogTailMessage(textRes = R.string.common_loading, modifier = modifier)
        state.missing -> LogTailMessage(textRes = R.string.log_tail_missing, modifier = modifier)
        state.lines.isEmpty() -> LogTailMessage(textRes = R.string.log_tail_empty, modifier = modifier)
        else -> {
            val defaultColor = MaterialTheme.colorScheme.onBackground.toArgb()
            val errorColor = MaterialTheme.colorScheme.error.toArgb()
            val warningColor = MaaTheme.palette.warning.content.toArgb()
            val actionColor = MaterialTheme.colorScheme.primary.toArgb()
            val loadEarlierText = stringResource(R.string.log_tail_load_earlier)
            val loadingText = stringResource(R.string.common_loading)
            val density = LocalDensity.current
            val horizontalPaddingPx = with(density) { MaaDesignTokens.Spacing.lg.roundToPx() }
            val verticalPaddingPx = with(density) { MaaDesignTokens.Spacing.lg.roundToPx() }
            val actionPaddingPx = with(density) { MaaDesignTokens.Spacing.sm.roundToPx() }
            val loadThresholdPx = with(density) { LOAD_THRESHOLD_DP.dpToPx(density.density) }

            val rendered by produceState<RenderedLog?>(
                initialValue = null,
                key1 = state.revision,
                key2 = errorColor,
                key3 = warningColor,
            ) {
                val lines = state.lines
                val revision = state.revision
                val wasPrepend = state.lastLoadWasPrepend
                value = withContext(MaaDispatchers.IO) {
                    RenderedLog(
                        revision = revision,
                        wasPrepend = wasPrepend,
                        text = buildColoredLogSpannable(lines, errorColor, warningColor),
                    )
                }
            }

            val latestHasMore by rememberUpdatedState(state.hasMore)
            val latestLoadingEarlier by rememberUpdatedState(state.loadingEarlier)
            val latestOnLoadEarlier by rememberUpdatedState { viewModel.loadEarlier() }
            val viewHolder = remember { LogViewHolder() }

            AndroidView(
                modifier = modifier,
                factory = { context ->
                    val scrollView = LogScrollView(context).apply {
                        overScrollMode = View.OVER_SCROLL_NEVER
                        isFillViewport = true
                        // 防止可选 TextView 在首帧抢焦点把滚动位置拉回顶部
                        descendantFocusability = ViewGroup.FOCUS_BEFORE_DESCENDANTS
                        isFocusableInTouchMode = true
                    }
                    val container = LinearLayout(context).apply {
                        orientation = LinearLayout.VERTICAL
                        layoutParams = ViewGroup.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT,
                            ViewGroup.LayoutParams.WRAP_CONTENT,
                        )
                        setPadding(horizontalPaddingPx, verticalPaddingPx, horizontalPaddingPx, verticalPaddingPx)
                    }
                    val header = TextView(context).apply {
                        layoutParams = LinearLayout.LayoutParams(
                            LinearLayout.LayoutParams.MATCH_PARENT,
                            LinearLayout.LayoutParams.WRAP_CONTENT,
                        )
                        gravity = Gravity.CENTER
                        setPadding(0, actionPaddingPx, 0, actionPaddingPx)
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, HEADER_TEXT_SP)
                        setOnClickListener {
                            if (latestHasMore && !latestLoadingEarlier) latestOnLoadEarlier()
                        }
                    }
                    val body = TextView(context).apply {
                        layoutParams = LinearLayout.LayoutParams(
                            LinearLayout.LayoutParams.MATCH_PARENT,
                            LinearLayout.LayoutParams.WRAP_CONTENT,
                        )
                        typeface = Typeface.MONOSPACE
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, LOG_TEXT_SP)
                        setLineSpacing(0f, LOG_LINE_SPACING_MULT)
                        setTextIsSelectable(true)
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                            breakStrategy = Layout.BREAK_STRATEGY_SIMPLE
                            hyphenationFrequency = Layout.HYPHENATION_FREQUENCY_NONE
                        }
                    }
                    container.addView(header)
                    container.addView(body)
                    scrollView.addView(container)

                    fun loadEarlierIfNeeded() {
                        if (viewHolder.initialized &&
                            !viewHolder.adjustingScroll &&
                            scrollView.scrollY <= loadThresholdPx &&
                            latestHasMore &&
                            !latestLoadingEarlier
                        ) {
                            latestOnLoadEarlier()
                        }
                    }
                    // Keep the thumb's range stable until the user lets go.
                    scrollView.onThumbReleased = ::loadEarlierIfNeeded
                    scrollView.setOnScrollChangeListener { _, _, scrollY, _, oldScrollY ->
                        if (scrollY < oldScrollY && !scrollView.draggingThumb) loadEarlierIfNeeded()
                    }

                    viewHolder.scrollView = scrollView
                    viewHolder.container = container
                    viewHolder.headerView = header
                    viewHolder.bodyView = body
                    scrollView
                },
                update = { scrollView ->
                    val container = viewHolder.container ?: return@AndroidView
                    val header = viewHolder.headerView ?: return@AndroidView
                    val body = viewHolder.bodyView ?: return@AndroidView

                    scrollView.thumbColor = defaultColor
                    body.setTextColor(defaultColor)
                    header.setTextColor(actionColor)
                    header.visibility = if (state.hasMore) View.VISIBLE else View.GONE
                    header.text = if (state.loadingEarlier) loadingText else loadEarlierText
                    header.isEnabled = !state.loadingEarlier

                    val current = rendered ?: return@AndroidView
                    if (viewHolder.appliedRevision == current.revision &&
                        viewHolder.appliedErrorColor == errorColor &&
                        viewHolder.appliedWarningColor == warningColor
                    ) {
                        return@AndroidView
                    }

                    val isColorOnlyRefresh = viewHolder.appliedRevision == current.revision
                    val oldHeight = container.height
                    val oldScrollY = scrollView.scrollY
                    viewHolder.appliedRevision = current.revision
                    viewHolder.appliedErrorColor = errorColor
                    viewHolder.appliedWarningColor = warningColor

                    when {
                        isColorOnlyRefresh -> {
                            body.text = current.text
                        }

                        !current.wasPrepend -> {
                            viewHolder.initialized = false
                            viewHolder.adjustingScroll = true
                            body.text = current.text
                            val jumpToBottom = {
                                val targetY = maxOf(0, container.height - scrollView.height)
                                scrollView.scrollTo(0, targetY)
                                viewHolder.adjustingScroll = false
                                viewHolder.initialized = true
                            }
                            var listener: View.OnLayoutChangeListener? = null
                            listener = View.OnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
                                container.removeOnLayoutChangeListener(listener)
                                // 等 layout 完成再滚到底，避免首帧高度未展开导致停在顶部
                                if (container.height > 0 && scrollView.height > 0) {
                                    jumpToBottom()
                                } else {
                                    scrollView.post { jumpToBottom() }
                                }
                            }
                            container.addOnLayoutChangeListener(listener)
                            // 若文本未触发布局尺寸变化，兜底在布局完成后初始化
                            scrollView.post {
                                if (!viewHolder.initialized && !container.isLayoutRequested) {
                                    container.removeOnLayoutChangeListener(listener)
                                    jumpToBottom()
                                }
                            }
                        }

                        else -> {
                            viewHolder.adjustingScroll = true
                            body.text = current.text
                            var listener: View.OnLayoutChangeListener? = null
                            listener = View.OnLayoutChangeListener { _, _, top, _, bottom, _, _, _, _ ->
                                container.removeOnLayoutChangeListener(listener)
                                val delta = (bottom - top) - oldHeight
                                val targetY = (oldScrollY + delta).coerceAtLeast(0)
                                scrollView.scrollTo(0, targetY)
                                viewHolder.adjustingScroll = false
                            }
                            container.addOnLayoutChangeListener(listener)
                            scrollView.post {
                                if (viewHolder.adjustingScroll && !container.isLayoutRequested) {
                                    container.removeOnLayoutChangeListener(listener)
                                    val delta = container.height - oldHeight
                                    scrollView.scrollTo(0, (oldScrollY + delta).coerceAtLeast(0))
                                    viewHolder.adjustingScroll = false
                                }
                            }
                        }
                    }
                },
            )
        }
    }
}

private data class RenderedLog(
    val revision: Int,
    val wasPrepend: Boolean,
    val text: CharSequence,
)

private class LogViewHolder {
    var scrollView: ScrollView? = null
    var container: LinearLayout? = null
    var headerView: TextView? = null
    var bodyView: TextView? = null
    var appliedRevision: Int = -1
    var appliedErrorColor: Int = 0
    var appliedWarningColor: Int = 0
    var initialized: Boolean = false
    var adjustingScroll: Boolean = false
}

private fun buildColoredLogSpannable(
    lines: List<LogTailLine>,
    errorColor: Int,
    warningColor: Int,
): SpannableStringBuilder {
    val builder = SpannableStringBuilder()
    for (index in lines.indices) {
        val item = lines[index]
        val start = builder.length
        builder.append(item.text)
        val end = builder.length
        if (end > start) {
            when (item.level) {
                LogLineLevel.ERROR -> builder.setSpan(
                    ForegroundColorSpan(errorColor),
                    start,
                    end,
                    Spanned.SPAN_EXCLUSIVE_EXCLUSIVE,
                )

                LogLineLevel.WARNING -> builder.setSpan(
                    ForegroundColorSpan(warningColor),
                    start,
                    end,
                    Spanned.SPAN_EXCLUSIVE_EXCLUSIVE,
                )

                LogLineLevel.NORMAL -> Unit
            }
        }
        if (index < lines.lastIndex) builder.append('\n')
    }
    return builder
}

@Composable
private fun LogTailMessage(textRes: Int, modifier: Modifier = Modifier) {
    Box(
        modifier = modifier.padding(MaaDesignTokens.Spacing.lg),
        contentAlignment = Alignment.TopStart,
    ) {
        Text(
            text = stringResource(textRes),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

private fun Int.dpToPx(density: Float): Int = (this * density + 0.5f).toInt()

private const val LOG_TEXT_SP = 11f
private const val HEADER_TEXT_SP = 13f
private const val LOG_LINE_SPACING_MULT = 1.15f
private const val LOAD_THRESHOLD_DP = 160
