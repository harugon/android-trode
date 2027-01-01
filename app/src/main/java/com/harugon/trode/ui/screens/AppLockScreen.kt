package com.harugon.trode.ui.screens

import android.content.Context
import android.os.CancellationSignal
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleStartEffect
import com.harugon.trode.R
import com.harugon.trode.i18n.txt
import com.harugon.trode.lock.AuthResult
import com.harugon.trode.lock.DeviceAuth

/**
 * アプリのロックの画面（記録は何も出さない）
 *
 * 開いたらすぐに確認を出す。本人がやめたら、ボタンを押すまで出し直さない（閉じても閉じても出てくるのを避ける）。
 *
 * @param authenticate 本人の確認を出す（テストで差し替える）
 */
@Composable
fun AppLockScreen(
    onUnlock: () -> Unit,
    authenticate: (Context, String, (AuthResult) -> Unit) -> CancellationSignal = DeviceAuth::show
) {
    val context = LocalContext.current
    var signal by remember { mutableStateOf<CancellationSignal?>(null) }
    var declined by remember { mutableStateOf(false) }
    // 確認の画面が出ている間に画面が隠れて戻っても、出し直さない（端末によっては PIN の画面が全画面で重なる）
    var asking by remember { mutableStateOf(false) }
    val ask = {
        signal?.cancel()
        asking = true
        signal = authenticate(context, txt(R.string.unlock_trode)) { result ->
            asking = false
            declined = result == AuthResult.DECLINED
            if (result == AuthResult.OK) onUnlock()
        }
    }
    LifecycleStartEffect(Unit) {
        if (!declined && !asking) ask()
        onStopOrDispose { }
    }
    DisposableEffect(Unit) { onDispose { signal?.cancel() } }
    Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Column(
            modifier = Modifier.fillMaxSize().safeDrawingPadding().padding(24.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterVertically),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Icon(Icons.Default.Lock, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(40.dp))
            Text(txt(R.string.trode_is_locked), style = MaterialTheme.typography.headlineSmall, textAlign = TextAlign.Center)
            Button(onClick = ask, modifier = Modifier.heightIn(min = 56.dp)) { Text(txt(R.string.unlock)) }
        }
    }
}

/**
 * ロック中は [content] の代わりに [lockScreen] だけを出す
 *
 * ダイアログは別のウィンドウなので、上に重ねるだけでは隠せない。中身ごと外し、開いていた画面・入力は覚えておいて、
 * 外したら続きから出す（画面を回転したときと同じ扱い）。
 */
@Composable
fun AppLockGate(locked: Boolean, lockScreen: @Composable () -> Unit, content: @Composable () -> Unit) {
    val holder = rememberSaveableStateHolder()
    if (locked) lockScreen() else holder.SaveableStateProvider("app", content)
}
