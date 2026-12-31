package com.playertwo.controlegithub

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.work.WorkInfo

internal enum class ReleaseDownloadStep { IDLE, RUNNING, DONE, FAILED }

/** Bytes que o aparelho já recebeu. Sem o total, não há fração a mostrar. */
internal data class ReleaseDownloadProgress(
    val downloaded: Long,
    val total: Long,
) {
    val fraction: Float? get() = if (total > 0) (downloaded.toFloat() / total).coerceIn(0f, 1f) else null

    val label: String
        get() =
            if (total > 0) {
                "${(downloaded * PERCENT / total).coerceIn(0, PERCENT)}% · " +
                    "${formatByteSize(downloaded)} de ${formatByteSize(total)}"
            } else if (downloaded > 0) {
                "${formatByteSize(downloaded)} baixados"
            } else {
                "Preparando download…"
            }

    private companion object {
        const val PERCENT = 100L
    }
}

internal data class ReleaseDownloadView(
    val step: ReleaseDownloadStep,
    val message: String? = null,
    val progress: ReleaseDownloadProgress? = null,
    val canRetry: Boolean = true,
)

internal fun releaseDownloadView(info: WorkInfo?): ReleaseDownloadView =
    when (info?.state) {
        WorkInfo.State.ENQUEUED, WorkInfo.State.BLOCKED, WorkInfo.State.RUNNING -> {
            ReleaseDownloadView(
                step = ReleaseDownloadStep.RUNNING,
                progress =
                    ReleaseDownloadProgress(
                        downloaded = info.progress.getLong(ReleaseDownloadKeys.DOWNLOADED, 0),
                        total = info.progress.getLong(ReleaseDownloadKeys.TOTAL, -1),
                    ),
            )
        }

        WorkInfo.State.SUCCEEDED -> {
            ReleaseDownloadView(ReleaseDownloadStep.DONE, downloadHashLabel(info))
        }

        WorkInfo.State.FAILED -> {
            ReleaseDownloadView(
                step = ReleaseDownloadStep.FAILED,
                message = downloadFailureLabel(info),
                canRetry = info.outputData.getString(ReleaseDownloadKeys.ERROR) != "hash_mismatch",
            )
        }

        else -> {
            ReleaseDownloadView(ReleaseDownloadStep.IDLE)
        }
    }

@Composable
internal fun ReleaseDownloadActions(
    view: ReleaseDownloadView,
    onDownload: () -> Unit,
    onCancel: () -> Unit,
    onInstall: () -> Unit,
) = SwapContent(
    target = view,
    contentAlignment = Alignment.CenterEnd,
    contentKey = ReleaseDownloadView::step,
) { shown ->
    Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(4.dp)) {
        when (shown.step) {
            ReleaseDownloadStep.IDLE -> {
                Button(onClick = onDownload, modifier = Modifier.minTouchTargetHeight()) { Text("Baixar") }
            }

            ReleaseDownloadStep.RUNNING -> {
                Button(onClick = onCancel, modifier = Modifier.minTouchTargetHeight()) { Text("Cancelar") }
            }

            ReleaseDownloadStep.DONE -> {
                Text(
                    shown.message.orEmpty(),
                    fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.politeLiveRegion(),
                )
                Button(onClick = onInstall, modifier = Modifier.minTouchTargetHeight()) { Text("Instalar") }
            }

            ReleaseDownloadStep.FAILED -> {
                Text(
                    shown.message.orEmpty(),
                    fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.politeLiveRegion(),
                )
                if (shown.canRetry) {
                    Button(onClick = onDownload, modifier = Modifier.minTouchTargetHeight()) {
                        Text("Tentar novamente")
                    }
                }
            }
        }
    }
}

/** Barra com os bytes recebidos; sem o total publicado, só indica que está em andamento. */
@Composable
internal fun ReleaseDownloadBar(progress: ReleaseDownloadProgress?) =
    ExpandingNotice(progress) { shown ->
        Column(Modifier.padding(top = 10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            val bar = Modifier.fillMaxWidth().testTag("release_download_bar")
            when (val fraction = shown.fraction) {
                null -> {
                    LinearProgressIndicator(bar)
                }

                else -> {
                    val followed = followed(fraction)
                    LinearProgressIndicator(progress = { followed }, modifier = bar)
                }
            }
            Text(shown.label, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }

private fun downloadHashLabel(info: WorkInfo): String =
    when (info.outputData.getString(ReleaseDownloadKeys.HASH_STATUS)) {
        "verified" -> "Baixado · SHA-256 confere (${info.outputData.getString(ReleaseDownloadKeys.HASH_SOURCE)})"
        else -> "Baixado · sem hash publicado"
    }

private fun downloadFailureLabel(info: WorkInfo): String =
    when (info.outputData.getString(ReleaseDownloadKeys.ERROR)) {
        "hash_mismatch" -> {
            val source = info.outputData.getString(ReleaseDownloadKeys.HASH_SOURCE)
            "Hash não confere com ${source?.takeIf(String::isNotBlank) ?: "a fonte publicada"}; arquivo descartado."
        }

        "no_space" -> {
            "Espaço insuficiente para baixar o APK."
        }

        "session" -> {
            "Conecte-se ao GitHub para baixar este asset."
        }

        "storage_permission" -> {
            "Não foi possível acessar o local escolhido."
        }

        "http_401", "http_403" -> {
            "Sua sessão não tem acesso a este asset."
        }

        "http_404" -> {
            "Este asset não está mais disponível."
        }

        "size_mismatch" -> {
            "O tamanho recebido não confere; arquivo descartado."
        }

        else -> {
            "Falha no download ou na gravação. Verifique a conexão e o espaço disponível."
        }
    }
