package com.harugon.trode.ui.components

import android.content.ComponentCallbacks2
import android.content.res.Configuration
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import org.maplibre.android.MapLibre
import org.maplibre.android.maps.MapView

internal class MapViewHandle(val view: MapView) {
    var disposed = false
    var generation = 0
    val cleanup = mutableListOf<() -> Unit>()
    fun destroy() {
        if (disposed) return
        disposed = true
        generation++
        cleanup.toList().forEach { runCatching { it() } }
        cleanup.clear()
        view.onDestroy()
    }
}

/** 地図の生成から破棄までを同じライフサイクルに結び付ける。 */
@Composable
internal fun rememberMapViewWithLifecycle(): MapViewHandle {
    val context = LocalContext.current
    val owner = LocalLifecycleOwner.current
    val handle = remember(context, owner) {
        MapLibre.getInstance(context)
        MapViewHandle(MapView(context).apply { onCreate(null) })
    }
    DisposableEffect(owner, handle) {
        val mapView = handle.view
        val callbacks = object : ComponentCallbacks2 {
            override fun onLowMemory() { if (!handle.disposed) mapView.onLowMemory() }
            override fun onTrimMemory(level: Int) { if (level >= ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW) onLowMemory() }
            override fun onConfigurationChanged(newConfig: Configuration) = Unit
        }
        context.registerComponentCallbacks(callbacks)
        val observer = LifecycleEventObserver { _, event ->
            if (!handle.disposed) when (event) {
                Lifecycle.Event.ON_START -> mapView.onStart()
                Lifecycle.Event.ON_RESUME -> mapView.onResume()
                Lifecycle.Event.ON_PAUSE -> mapView.onPause()
                Lifecycle.Event.ON_STOP -> mapView.onStop()
                Lifecycle.Event.ON_DESTROY -> handle.destroy()
                else -> Unit
            }
        }
        owner.lifecycle.addObserver(observer)
        onDispose {
            owner.lifecycle.removeObserver(observer)
            context.unregisterComponentCallbacks(callbacks)
            if (!handle.disposed) {
                val state = owner.lifecycle.currentState
                if (state.isAtLeast(Lifecycle.State.RESUMED)) mapView.onPause()
                if (state.isAtLeast(Lifecycle.State.STARTED)) mapView.onStop()
                handle.destroy()
            }
        }
    }
    return handle
}
