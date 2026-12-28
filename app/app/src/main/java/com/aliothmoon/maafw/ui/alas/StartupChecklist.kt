package com.aliothmoon.maafw.ui.alas

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import com.aliothmoon.maafw.R
import com.aliothmoon.maafw.constant.DefaultDisplayConfig
import com.aliothmoon.maafw.privileged.PrivilegedServiceState
import com.aliothmoon.maafw.proot.ProotPhase
import com.aliothmoon.maafw.proot.ProotSnapshot
import com.aliothmoon.maafw.proot.StartupStep
import com.aliothmoon.maafw.proot.StartupStepState
import com.aliothmoon.maafw.proot.StepStatus
import com.aliothmoon.maafw.proot.TransferProgress
import com.aliothmoon.maafw.proot.TransferStage
import com.aliothmoon.maafw.service.HostSnapshot
import com.aliothmoon.maafw.theme.MaaDesignTokens
import com.aliothmoon.maafw.theme.MaaTheme
import com.aliothmoon.maafw.ui.components.MaaButton
import java.util.Locale

// The host can finish before the UI opens or reconnect during an update.
// Its steps must not advance the independent runtime checklist.
internal fun HostSnapshot.startupSteps(): List<StartupStepState> {
    val privilege = when (connection) {
        PrivilegedServiceState.Connecting -> StepStatus.ACTIVE
        PrivilegedServiceState.Connected -> StepStatus.DONE
        PrivilegedServiceState.Disconnected -> StepStatus.SKIPPED
        PrivilegedServiceState.Died, PrivilegedServiceState.Error -> StepStatus.WARNING
    }
    val pending = if (privilege == StepStatus.ACTIVE) StepStatus.WAITING else StepStatus.SKIPPED
    val display = when {
        !privilegedConnected -> pending
        vdDisplayId != DefaultDisplayConfig.DISPLAY_NONE -> StepStatus.DONE
        displayFailed -> StepStatus.WARNING
        else -> StepStatus.ACTIVE
    }
    val bridge = when {
        !privilegedConnected -> pending
        bridgeReachable -> StepStatus.DONE
        bridgeChecked -> StepStatus.WARNING
        else -> StepStatus.ACTIVE
    }
    return listOf(
        StartupStepState(StartupStep.PRIVILEGED, privilege),
        StartupStepState(StartupStep.DISPLAY, display),
        StartupStepState(StartupStep.BRIDGE, bridge),
    )
}

@Composable
internal fun StartupChecklist(
    snapshot: ProotSnapshot, host: HostSnapshot, avatar: Painter?, failureText: String?, onRetry: () -> Unit,
) {
    val steps = remember(host, snapshot.startup) { host.startupSteps() + snapshot.startup.steps }
    val processed = steps.count {
        it.status == StepStatus.DONE || it.status == StepStatus.WARNING || it.status == StepStatus.SKIPPED
    }
    val colors = MaterialTheme.colorScheme
    val spacing = MaaDesignTokens.Spacing
    val target = remember { BringIntoViewRequester() }
    LaunchedEffect(snapshot.startup.current, failureText, snapshot.transfer?.stage) {
        if (failureText != null || snapshot.startup.current != null) target.bringIntoView()
    }
    Column(
        modifier = Modifier.widthIn(max = 416.dp).fillMaxWidth().verticalScroll(rememberScrollState()),
    ) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = spacing.md, vertical = spacing.lg),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(spacing.md),
        ) {
            AlasAvatar(avatar)
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(spacing.xs)) {
                Text(stringResource(R.string.startup_checklist), style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.SemiBold)
                if (failureText == null) {
                    val phase = when (snapshot.phase) {
                        ProotPhase.PREPARING -> R.string.proot_phase_preparing
                        ProotPhase.UPDATING -> R.string.proot_phase_updating
                        ProotPhase.STARTING -> R.string.proot_phase_starting
                        else -> R.string.alas_webui_loading
                    }
                    Text(stringResource(phase), style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
                }
            }
            Text(
                buildAnnotatedString {
                    withStyle(MaterialTheme.typography.titleLarge.toSpanStyle().copy(
                        fontWeight = FontWeight.SemiBold, color = colors.onSurface,
                    )) { append(processed.toString()) }
                    append(" / ${steps.size}")
                },
                style = MaterialTheme.typography.bodyMedium,
                color = colors.onSurfaceVariant,
            )
        }
        steps.forEachIndexed { index, entry ->
            val statusText = when (entry.status) {
                StepStatus.WAITING -> R.string.startup_waiting
                StepStatus.ACTIVE -> R.string.startup_active
                StepStatus.DONE -> R.string.startup_done
                StepStatus.WARNING -> R.string.startup_warning
                StepStatus.FAILED -> R.string.startup_failed
                StepStatus.SKIPPED -> R.string.startup_skipped
            }
            val label = when (entry.step) {
                StartupStep.PRIVILEGED -> R.string.startup_privileged
                StartupStep.DISPLAY -> R.string.startup_display
                StartupStep.BRIDGE -> R.string.startup_bridge
                StartupStep.RUNTIME -> R.string.startup_runtime
                StartupStep.CLEANUP -> R.string.startup_cleanup
                StartupStep.RESTORE -> R.string.startup_restore
                StartupStep.OVERLAY -> R.string.startup_overlay
                StartupStep.ENVIRONMENT -> R.string.startup_environment
                StartupStep.CONFIG -> R.string.startup_config
                StartupStep.UPDATE -> R.string.startup_update
                StartupStep.PATCHES -> R.string.startup_patches
                StartupStep.ARGUMENTS -> R.string.startup_arguments
                StartupStep.SESSION -> R.string.startup_session
                StartupStep.SERVICES -> R.string.startup_services
            }
            val status = entry.status
            val active = status == StepStatus.ACTIVE
            val failed = status == StepStatus.FAILED
            val tint = when (status) {
                StepStatus.DONE -> MaaTheme.palette.success.content
                StepStatus.ACTIVE -> MaaTheme.palette.info.content
                StepStatus.WARNING -> MaaTheme.palette.warning.content
                StepStatus.FAILED -> colors.error
                else -> colors.onSurfaceVariant
            }
            val transfer = snapshot.transfer.takeIf { active && entry.step == StartupStep.UPDATE }
            val rowTarget = if (failureText == null && entry.step == snapshot.startup.current) {
                Modifier.bringIntoViewRequester(target)
            } else Modifier
            val description = stringResource(statusText)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .then(rowTarget)
                    .background(if (active || failed) tint.copy(alpha = 0.12f) else Color.Transparent, RoundedCornerShape(8.dp))
                    .heightIn(min = if (active || failed) 46.dp else 40.dp)
                    .padding(start = spacing.md, end = 32.dp)
                    .semantics(mergeDescendants = true) {
                        if (status == StepStatus.DONE || status == StepStatus.WAITING) stateDescription = description
                    },
                horizontalArrangement = Arrangement.spacedBy(spacing.md),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                StepMarker(status, tint, index != 0 && entry.step != StartupStep.RUNTIME,
                    index != steps.lastIndex && entry.step != StartupStep.BRIDGE)
                Column(Modifier.weight(1f).padding(vertical = spacing.sm)) {
                    Text(
                        stringResource(label),
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = if (active || failed) FontWeight.SemiBold else FontWeight.Normal,
                        color = if (status == StepStatus.DONE) colors.onSurface else tint,
                    )
                    if (transfer != null) TransferDetails(transfer)
                }
                if (transfer == null && status != StepStatus.DONE && status != StepStatus.WAITING) {
                    Text(
                        description,
                        modifier = Modifier.widthIn(max = 94.dp),
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = tint,
                    )
                }
            }
        }
        if (failureText != null) {
            Column(
                Modifier.fillMaxWidth().bringIntoViewRequester(target).padding(top = spacing.md),
                verticalArrangement = Arrangement.spacedBy(spacing.md),
            ) {
                Text(failureText, color = colors.error, style = MaterialTheme.typography.bodyMedium)
                MaaButton(onClick = onRetry, modifier = Modifier.fillMaxWidth()) {
                    Text(stringResource(R.string.alas_webui_retry))
                }
            }
        }
    }
}

@Composable
private fun StepMarker(status: StepStatus, tint: Color, before: Boolean, after: Boolean) {
    val size = MaaDesignTokens.IconContainer.xs
    val line = MaterialTheme.colorScheme.outlineVariant
    Box(
        modifier = Modifier.size(size).drawBehind {
            val gap = 10.dp.toPx()
            if (before) drawLine(line, Offset(center.x, -gap), Offset(center.x, 0f), 1.dp.toPx())
            if (after) drawLine(line, Offset(center.x, this.size.height), Offset(center.x, this.size.height + gap), 1.dp.toPx())
        },
        contentAlignment = Alignment.Center,
    ) {
        when (status) {
            StepStatus.ACTIVE -> CircularProgressIndicator(Modifier.size(size), color = tint, strokeWidth = 2.dp)
            StepStatus.WAITING -> Box(Modifier.size(MaaDesignTokens.IconSize.xs).border(1.dp, tint, CircleShape))
            StepStatus.SKIPPED -> Box(Modifier.size(9.dp, 2.dp).background(tint))
            else -> {
                val icon = when (status) {
                    StepStatus.DONE -> Icons.Outlined.Check
                    StepStatus.WARNING -> Icons.Outlined.WarningAmber
                    else -> Icons.Outlined.Close
                }
                Icon(
                    icon, contentDescription = null,
                    modifier = Modifier.size(size).background(tint.copy(alpha = .15f), CircleShape).padding(2.dp),
                    tint = tint,
                )
            }
        }
    }
}

@Composable
private fun TransferDetails(transfer: TransferProgress) {
    val fraction = transfer.fraction.takeIf { transfer.stage == TransferStage.DOWNLOAD }
    val modifier = Modifier.fillMaxWidth().padding(vertical = MaaDesignTokens.Spacing.sm)
    if (fraction == null) LinearProgressIndicator(modifier = modifier)
    else LinearProgressIndicator(progress = { fraction }, modifier = modifier)
    Text(
        when {
            transfer.stage == TransferStage.UNPACK -> stringResource(R.string.transfer_unpacking)
            fraction == null -> stringResource(
                R.string.transfer_unknown, formatTransferBytes(transfer.downloadedBytes),
                formatTransferBytes(transfer.bytesPerSecond),
            )
            else -> stringResource(
                R.string.transfer_known, formatTransferBytes(transfer.downloadedBytes),
                formatTransferBytes(transfer.totalBytes!!), (fraction * 100).toInt(),
                formatTransferBytes(transfer.bytesPerSecond),
            )
        },
        style = MaterialTheme.typography.bodySmall,
    )
}

internal fun formatTransferBytes(bytes: Long): String = when {
    bytes >= 1024L * 1024 * 1024 -> String.format(Locale.US, "%.1f GiB", bytes / (1024.0 * 1024 * 1024))
    bytes >= 1024L * 1024 -> String.format(Locale.US, "%.1f MiB", bytes / (1024.0 * 1024))
    bytes >= 1024 -> String.format(Locale.US, "%.1f KiB", bytes / 1024.0)
    else -> "$bytes B"
}
