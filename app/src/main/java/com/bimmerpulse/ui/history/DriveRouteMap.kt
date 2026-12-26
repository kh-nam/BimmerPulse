package com.bimmerpulse.ui.history

import android.graphics.Color as AndroidColor
import android.graphics.Paint
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.LayerDrawable
import android.view.MotionEvent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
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

private val ROUTE_COLOR = AndroidColor.rgb(0x1F, 0xB6, 0xFF)
private val ROUTE_EDGE_COLOR = AndroidColor.rgb(0x0B, 0x7E, 0xC8)
private const val ROUTE_WIDTH_DP = 6f
private const val ROUTE_EDGE_WIDTH_DP = 9f

/** The position at the touched time: a dark dot with a white ring and a soft halo, so it stands out on the line. */
private val POSITION_COLOR = AndroidColor.rgb(0x0A, 0x3D, 0x91)
private const val POSITION_DOT_DP = 14f
private const val POSITION_RING_DP = 2.5f
private const val POSITION_HALO_DP = 28f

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
                when (event.actionMasked) {
                    MotionEvent.ACTION_DOWN -> v.parent?.requestDisallowInterceptTouchEvent(true)
                    MotionEvent.ACTION_MOVE -> state.userMoved = true // the view is the user's now: no more fitting
                }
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

    Box(modifier = modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp))) {
        AndroidView(
            factory = { map },
            modifier = Modifier.fillMaxSize(),
            update = { view ->
                // Touching the charts only moves the marker: the route is made again only when its positions change
                // (the list is a new one then), not for every touched time of a long drive.
                if (locations !== state.drawn) {
                    state.drawn = locations
                    drawRoute(view, state, locations.map { GeoPoint(it.latitude, it.longitude) })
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
                        icon = positionIcon(view.resources.displayMetrics.density)
                        setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_CENTER)
                        setInfoWindow(null)
                    }.also { view.overlays.add(it); state.marker = it }
                    m.position = point
                }
                view.invalidate()
            }
        )
        // Required by the OpenStreetMap licence wherever its map is shown.
        Text(
            "© OpenStreetMap contributors",
            color = Color(0xFF333333),
            fontSize = 9.sp,
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .background(Color.White.copy(alpha = 0.7f), RoundedCornerShape(topStart = 4.dp))
                .padding(horizontal = 4.dp, vertical = 1.dp)
        )
    }
}

/** Puts [points] on the lines (and the dot of a one-place route), and fits the view to them. */
private fun drawRoute(view: MapView, state: MapState, points: List<GeoPoint>) {
    if (state.line == null) {
        // A bright line on a darker, slightly wider one of the same shape: the line has an edge.
        val dp = view.resources.displayMetrics.density
        fun roadLine(color: Int, widthDp: Float) = Polyline(view).apply {
            outlinePaint.color = color
            outlinePaint.strokeWidth = widthDp * dp
            outlinePaint.strokeCap = Paint.Cap.ROUND
            outlinePaint.strokeJoin = Paint.Join.ROUND
            outlinePaint.isAntiAlias = true
        }.also { view.overlays.add(it) }
        state.casing = roadLine(ROUTE_EDGE_COLOR, ROUTE_EDGE_WIDTH_DP)
        state.line = roadLine(ROUTE_COLOR, ROUTE_WIDTH_DP)
    }
    state.casing?.setPoints(points)
    state.line?.setPoints(points)

    // A route that is one place has no line to see: it is shown as a point.
    val first = points.firstOrNull()
    val onePlace = first != null && points.all { it.latitude == first.latitude && it.longitude == first.longitude }
    if (onePlace) {
        val dot = state.dot ?: Marker(view).apply {
            icon = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(ROUTE_COLOR)
                setStroke(3, AndroidColor.WHITE)
                setSize(28, 28)
            }
            setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_CENTER)
            setInfoWindow(null)
        }.also { view.overlays.add(0, it); state.dot = it }
        dot.position = first
    } else {
        state.dot?.let { view.overlays.remove(it) }
        state.dot = null
    }

    // Fitted when the route first shows, and again while it grows out of the view, until the user moves it.
    if (first != null && !state.userMoved && (!state.fitted || !state.shown.containsAll(points))) {
        state.fitted = true
        if (onePlace) {
            view.controller.setZoom(SINGLE_POINT_ZOOM)
            view.controller.setCenter(first)
            state.shown = BoundingBox.fromGeoPoints(listOf(first, first))
        } else {
            val box = BoundingBox.fromGeoPoints(points)
            state.shown = box
            // The view has no size before its first layout. Capped: a short route would be zoomed to the max.
            view.post { view.zoomToBoundingBox(box, false, 48, SINGLE_POINT_ZOOM, null) }
        }
    }
}

/** What the map view holds between updates. */
private class MapState {
    var line: Polyline? = null
    var casing: Polyline? = null
    var marker: Marker? = null
    var dot: Marker? = null
    var fitted = false

    /** The positions the lines were last made of. */
    var drawn: List<DriveLocation>? = null

    /** The route box the view was last fitted to. */
    var shown: BoundingBox = BoundingBox()
    var userMoved = false
}

private fun positionIcon(dp: Float): Drawable {
    val halo = GradientDrawable().apply {
        shape = GradientDrawable.OVAL
        setColor(AndroidColor.argb(0x40, 0x0A, 0x3D, 0x91))
        setSize((POSITION_HALO_DP * dp).toInt(), (POSITION_HALO_DP * dp).toInt())
    }
    val dot = GradientDrawable().apply {
        shape = GradientDrawable.OVAL
        setColor(POSITION_COLOR)
        setStroke((POSITION_RING_DP * dp).toInt(), AndroidColor.WHITE)
    }
    val inset = ((POSITION_HALO_DP - POSITION_DOT_DP) / 2 * dp).toInt()
    return LayerDrawable(arrayOf(halo, dot)).apply { setLayerInset(1, inset, inset, inset, inset) }
}

private fun BoundingBox.containsAll(points: List<GeoPoint>) =
    points.all { it.latitude in latSouth..latNorth && it.longitude in lonWest..lonEast }
