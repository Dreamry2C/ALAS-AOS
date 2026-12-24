package com.aliothmoon.maafw.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import com.aliothmoon.maafw.BuildConfig
import com.aliothmoon.maafw.R
import com.aliothmoon.maafw.theme.MaaDesignTokens
import com.aliothmoon.maafw.ui.alas.formatTransferBytes
import com.aliothmoon.maafw.update.AppUpdateCheckStatus
import com.aliothmoon.maafw.update.AppUpdateDownloadState
import com.aliothmoon.maafw.update.AppUpdateUiState
import com.aliothmoon.maafw.update.DownloadError
import java.io.File

@Composable
fun AppUpdateDialog(
    state: AppUpdateUiState,
    onDownload: () -> Unit,
    onCancelDownload: () -> Unit,
    onInstall: (File) -> Unit,
    onDismiss: () -> Unit,
    onDisablePrompts: () -> Unit,
    onOpenUrl: (String) -> Unit,
) {
    if (!state.promptVisible) return
    val available = state.checkStatus as? AppUpdateCheckStatus.UpdateAvailable ?: return
    val release = available.release
    val asset = available.apkAsset
    val download = state.downloadState
    val isDownloading = download is AppUpdateDownloadState.Downloading

    LaunchedEffect(download) {
        if (download is AppUpdateDownloadState.Downloaded) {
            onInstall(download.apkFile)
        }
    }

    AlertDialog(
        onDismissRequest = { if (!isDownloading) onDismiss() },
        properties = DialogProperties(
            dismissOnBackPress = !isDownloading,
            dismissOnClickOutside = !isDownloading,
        ),
        icon = { Icon(imageVector = Icons.Outlined.Info, contentDescription = null) },
        title = { Text(stringResource(R.string.app_update_dialog_title)) },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(MaaDesignTokens.Spacing.sm),
            ) {
                Text(
                    text = stringResource(
                        R.string.app_update_version_change,
                        BuildConfig.VERSION_NAME,
                        release.tagName,
                    ),
                    style = MaterialTheme.typography.titleSmall,
                )
                asset?.let {
                    Text(
                        text = if (it.sizeBytes > 0L) {
                            stringResource(
                                R.string.app_update_package_with_size,
                                it.name,
                                formatTransferBytes(it.sizeBytes),
                            )
                        } else {
                            stringResource(R.string.app_update_package_name, it.name)
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                if (release.notes.isNotBlank()) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 200.dp)
                            .verticalScroll(rememberScrollState()),
                    ) {
                        Text(
                            text = release.notes.trim(),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                when (download) {
                    AppUpdateDownloadState.Idle -> {
                        Text(
                            text = if (asset == null) {
                                stringResource(R.string.app_update_error_no_asset)
                            } else {
                                stringResource(R.string.app_update_prompt_only_hint)
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = if (asset == null) MaterialTheme.colorScheme.error
                            else MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        if (asset != null) {
                            TextButton(onClick = { onOpenUrl(release.htmlUrl) }) {
                                Text(stringResource(R.string.app_update_view_github))
                            }
                        }
                    }

                    is AppUpdateDownloadState.Downloading -> {
                        Text(
                            text = stringResource(R.string.app_update_downloading),
                            style = MaterialTheme.typography.bodyMedium,
                        )
                        val fraction = if (download.totalBytes > 0L) {
                            (download.doneBytes.toFloat() / download.totalBytes.toFloat()).coerceIn(0f, 1f)
                        } else {
                            null
                        }
                        if (fraction == null) {
                            LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                        } else {
                            LinearProgressIndicator(
                                progress = { fraction },
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }
                        Text(
                            text = if (fraction == null) {
                                stringResource(
                                    R.string.transfer_unknown,
                                    formatTransferBytes(download.doneBytes),
                                    formatTransferBytes(download.bytesPerSecond),
                                )
                            } else {
                                stringResource(
                                    R.string.transfer_known,
                                    formatTransferBytes(download.doneBytes),
                                    formatTransferBytes(download.totalBytes),
                                    (fraction * 100).toInt(),
                                    formatTransferBytes(download.bytesPerSecond),
                                )
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }

                    is AppUpdateDownloadState.Downloaded -> {
                        Text(
                            text = stringResource(R.string.app_update_downloaded),
                            style = MaterialTheme.typography.bodyMedium,
                        )
                    }

                    is AppUpdateDownloadState.Failed -> {
                        val message = when (download.reason) {
                            DownloadError.NO_ASSET -> stringResource(R.string.app_update_error_no_asset)
                            DownloadError.INSUFFICIENT_STORAGE -> stringResource(R.string.app_update_error_storage)
                            DownloadError.NETWORK_OR_VERIFY -> {
                                val detail = download.detail?.takeIf { it.isNotBlank() }
                                if (detail != null) {
                                    stringResource(R.string.app_update_error_download, detail)
                                } else {
                                    stringResource(R.string.app_update_error_download_generic)
                                }
                            }
                        }
                        Text(
                            text = message,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error,
                        )
                    }
                }
            }
        },
        confirmButton = {
            when (download) {
                AppUpdateDownloadState.Idle -> {
                    if (asset != null) {
                        TextButton(onClick = onDownload) {
                            Text(stringResource(R.string.app_update_download))
                        }
                    } else {
                        TextButton(onClick = { onOpenUrl(release.htmlUrl) }) {
                            Text(stringResource(R.string.app_update_view_github))
                        }
                    }
                }

                is AppUpdateDownloadState.Downloading -> {
                    TextButton(onClick = onCancelDownload) {
                        Text(stringResource(R.string.app_update_cancel_download))
                    }
                }

                is AppUpdateDownloadState.Downloaded -> {
                    TextButton(onClick = { onInstall(download.apkFile) }) {
                        Text(stringResource(R.string.app_update_install))
                    }
                }

                is AppUpdateDownloadState.Failed -> {
                    if (download.reason == DownloadError.NO_ASSET || asset == null) {
                        TextButton(onClick = { onOpenUrl(release.htmlUrl) }) {
                            Text(stringResource(R.string.app_update_view_github))
                        }
                    } else {
                        TextButton(onClick = onDownload) {
                            Text(stringResource(R.string.app_update_retry))
                        }
                    }
                }
            }
        },
        dismissButton = {
            when (download) {
                AppUpdateDownloadState.Idle -> {
                    Row {
                        TextButton(onClick = onDisablePrompts) {
                            Text(stringResource(R.string.app_update_disable_prompt))
                        }
                        TextButton(onClick = onDismiss) {
                            Text(stringResource(R.string.app_update_later))
                        }
                    }
                }

                is AppUpdateDownloadState.Downloading -> Unit

                is AppUpdateDownloadState.Downloaded -> {
                    TextButton(onClick = onDismiss) {
                        Text(stringResource(R.string.common_close))
                    }
                }

                is AppUpdateDownloadState.Failed -> {
                    Row {
                        TextButton(onClick = { onOpenUrl(release.htmlUrl) }) {
                            Text(stringResource(R.string.app_update_open_browser))
                        }
                        TextButton(onClick = onDismiss) {
                            Text(stringResource(R.string.common_close))
                        }
                    }
                }
            }
        },
    )
}
