package com.harugon.trode.ui.components

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.produceState
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import com.harugon.trode.photos.ImageLoader
import com.harugon.trode.time.LocalAppClock
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * 写真（端末の写真の URI か、Commons の画像の URL）を読み込んで表示する。読み込み中や失敗時には placeholder を表示する
 */
@Composable
fun AsyncPhoto(
    model: String,
    sizePx: Int,
    modifier: Modifier = Modifier,
    contentScale: ContentScale = ContentScale.Crop,
    contentDescription: String? = null,
    placeholder: (@Composable () -> Unit)? = null
) {
    val context = LocalContext.current
    val clock = LocalAppClock.current
    val bitmap by key(model, sizePx) {
        produceState<ImageBitmap?>(null) {
            value = withContext(Dispatchers.IO) { ImageLoader.load(context, model, sizePx, clock.millis())?.asImageBitmap() }
        }
    }
    val b = bitmap
    if (b == null) {
        if (placeholder != null) placeholder() else Box(modifier.background(MaterialTheme.colorScheme.surfaceVariant))
    } else {
        Image(bitmap = b, contentDescription = contentDescription, contentScale = contentScale, modifier = modifier)
    }
}
