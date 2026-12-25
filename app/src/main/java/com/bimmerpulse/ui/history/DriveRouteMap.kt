package com.bimmerpulse.ui.history

import android.graphics.Color as AndroidColor
import android.view.MotionEvent
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.bimmerpulse.data.drive.DriveLocation
import org.osmdroid.config.Configuration
import org.osmdroid.tileprovider.tilesource.TileSourceFactory
import org.osmdroid.util.BoundingBox
import org.osmdroid.util.GeoPoint
import org.osmdroid.views.MapView
import org.osmdroid.views.overlay.Marker
import org.osmdroid.views.overlay.Polyline
import java.io.File

/** Zoom used when the route is a single place. */
private const val SINGLE_POINT_ZOOM = 17.0

/**
 * The route of a drive as a line on the map, and a marker at [selected] (the position at the touched time of the
 * charts). The view fits the route when it first has one; later positions of a drive that is still recorded extend
 * the line without moving the view.
 */
@Composable
fun DriveRouteMap(locations: List<DriveLocation>, selected: DriveLocation?, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val state = remember { MapState() }
    val map = remember {
        Configuration.getInstance().apply {
            userAgentValue = context.packageName
            // Inside the app's own cache: no storage permission is needed.
            osmdroidBasePath = File(context.cacheDir, "osmdroid")
            osmdroidTileCache = File(context.cacheDir, "osmdroid/tiles")
        }
        MapView(context).apply {
            setTileSource(TileSourceFactory.MAPNIK)
            setMultiTouchControls(true)
            minZoomLevel = 3.0
            isTilesScaledToDpi = true
            // Lets the map be moved inside a scrolling parent.
            setOnTouchListener { v, event ->
                if (event.actionMasked == MotionEvent.ACTION_DOWN) v.parent?.requestDisallowInterceptTouchEvent(true)
                false
            }
        }
    }

    DisposableEffect(lifecycle, map) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> map.onResume()
                Lifecycle.Event.ON_PAUSE -> map.onPause()
                else -> Unit
            }
        }
        lifecycle.addObserver(observer)
        if (lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) map.onResume()
        onDispose {
            lifecycle.removeObserver(observer)
            map.onPause()
            map.onDetach()
        }
    }

    AndroidView(
        factory = { map },
        modifier = modifier.fillMaxWidth().height(220.dp).clip(RoundedCornerShape(12.dp)),
        update = { view ->
            val points = locations.map { GeoPoint(it.latitude, it.longitude) }
            if (state.line == null) {
                state.line = Polyline(view).apply {
                    outlinePaint.color = AndroidColor.rgb(0x42, 0xA5, 0xF5)
                    outlinePaint.strokeWidth = 8f
                }.also { view.overlays.add(it) }
            }
            state.line?.setPoints(points)

            if (!state.fitted && points.isNotEmpty()) {
                state.fitted = true
                val first = points.first()
                if (points.all { it.latitude == first.latitude && it.longitude == first.longitude }) {
                    view.controller.setZoom(SINGLE_POINT_ZOOM)
                    view.controller.setCenter(first)
                } else {
                    val box = BoundingBox.fromGeoPoints(points)
                    // The view has no size before its first layout.
                    view.post { view.zoomToBoundingBox(box, false, 48) }
                }
            }

            val marker = state.marker
            if (selected == null) {
                if (marker != null) {
                    view.overlays.remove(marker)
                    state.marker = null
                }
            } else {
                val point = GeoPoint(selected.latitude, selected.longitude)
                val m = marker ?: Marker(view).apply {
                    setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_BOTTOM)
                    setInfoWindow(null)
                }.also { view.overlays.add(it); state.marker = it }
                m.position = point
            }
            view.invalidate()
        }
    )
}

/** What the map view holds between updates. */
private class MapState {
    var line: Polyline? = null
    var marker: Marker? = null
    var fitted = false
}
