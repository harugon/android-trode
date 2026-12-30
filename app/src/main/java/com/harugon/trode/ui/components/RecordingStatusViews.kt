package com.harugon.trode.ui.components

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Error
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.GpsOff
import androidx.compose.material.icons.filled.HourglassTop
import androidx.compose.material.icons.filled.LocationDisabled
import androidx.compose.material.icons.filled.LocationSearching
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.LocationOff
import androidx.compose.material.icons.filled.MyLocation
import androidx.compose.material.icons.filled.PauseCircle
import androidx.compose.material.icons.filled.SdCardAlert
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.harugon.trode.R
import com.harugon.trode.i18n.txt
import com.harugon.trode.service.LocationWarning
import com.harugon.trode.service.RecordingStatus
import com.harugon.trode.service.WarningType

// 記録の状態の表示（タイムラインと設定で同じ見た目・文言を使う。状態の判定は RecordingStatusPolicy）

/** 状態ごとのアイコン（色だけで見分けさせない） */
val RecordingStatus.icon: ImageVector
    get() = when (this) {
        RecordingStatus.RECORDING -> Icons.Default.MyLocation
        RecordingStatus.STOPPED -> Icons.Default.PauseCircle
        RecordingStatus.WAITING_FIRST_FIX -> Icons.Default.LocationSearching
        RecordingStatus.LOCATION_DELAYED -> Icons.Default.HourglassTop
        RecordingStatus.LOCATION_STALE -> Icons.Default.GpsOff
        RecordingStatus.NEEDS_RECOVERY -> Icons.Default.Error
        RecordingStatus.SAVE_FAILED -> Icons.Default.SdCardAlert
        RecordingStatus.LOCATION_OFF -> Icons.Default.LocationDisabled
        RecordingStatus.NO_PERMISSION -> Icons.Default.Lock
    }

/** 状態の色（警告はエラーの色、注意は第3の色。記録中はアクセントの色） */
@Composable
fun RecordingStatus.color(): Color = when (tone) {
    RecordingStatus.Tone.NORMAL -> MaterialTheme.colorScheme.primary
    RecordingStatus.Tone.NEUTRAL -> MaterialTheme.colorScheme.onSurfaceVariant
    RecordingStatus.Tone.CAUTION -> MaterialTheme.colorScheme.tertiary
    RecordingStatus.Tone.ERROR -> MaterialTheme.colorScheme.error
}

/** 警告の種類ごとのアイコン */
private val WarningType.icon: ImageVector
    get() = when (this) {
        WarningType.NO_LOCATION_UPDATE -> Icons.Default.LocationOff
        WarningType.SERVICE_NOT_RUNNING -> Icons.Default.Error
        WarningType.SERVICE_START_FAILED -> Icons.Default.ErrorOutline
        WarningType.PERMISSION_DENIED -> Icons.Default.Lock
    }

/**
 * 記録の警告のバナー（タップすると復旧のダイアログを開く）
 */
@Composable
fun RecordingWarningBanner(
    warning: LocationWarning,
    onRecoveryClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Card(
        modifier = modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.large,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable(onClickLabel = txt(R.string.fix), role = Role.Button, onClick = onRecoveryClick)
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                imageVector = warning.type.icon,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onErrorContainer,
                modifier = Modifier.size(24.dp)
            )
            Spacer(modifier = Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = warning.message,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Medium,
                    color = MaterialTheme.colorScheme.onErrorContainer
                )
                Text(
                    text = txt(R.string.tap_to_fix),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onErrorContainer
                )
            }
            Icon(
                imageVector = Icons.Default.Refresh,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onErrorContainer
            )
        }
    }
}

/**
 * 記録のサービスの復旧ダイアログ
 *
 * @param onRecover サービスを再起動する
 * @param onLater 警告を消して閉じる
 */
@Composable
fun ServiceRecoveryDialog(
    warning: LocationWarning?,
    onRecover: () -> Unit,
    onLater: () -> Unit,
    onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        icon = {
            Icon(
                imageVector = Icons.Default.Warning,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.error
            )
        },
        title = { Text(txt(R.string.fix_the_service)) },
        text = {
            Column {
                Text(warning?.message ?: txt(R.string.there_is_a_problem_with_the_service))
                Spacer(modifier = Modifier.height(8.dp))
                Text(
                    txt(R.string.restart_the_service_to_fix_the_problem),
                    style = MaterialTheme.typography.bodySmall
                )
            }
        },
        confirmButton = { TextButton(onClick = onRecover) { Text(txt(R.string.restart)) } },
        dismissButton = { TextButton(onClick = onLater) { Text(txt(R.string.later)) } }
    )
}
