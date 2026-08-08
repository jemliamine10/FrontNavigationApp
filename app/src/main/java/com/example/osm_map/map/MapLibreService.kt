package com.example.osm_map.map

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.BitmapFactory
import androidx.core.graphics.toColorInt
import com.example.osm_map.R
import org.maplibre.android.MapLibre
import org.maplibre.android.camera.CameraUpdateFactory
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.location.LocationComponent
import org.maplibre.android.location.LocationComponentActivationOptions
import org.maplibre.android.location.LocationComponentOptions
import org.maplibre.android.location.modes.CameraMode
import org.maplibre.android.location.modes.RenderMode
import org.maplibre.android.maps.MapLibreMap
import org.maplibre.android.maps.Style
import org.maplibre.android.style.layers.LineLayer
import org.maplibre.android.style.layers.Property
import org.maplibre.android.style.layers.PropertyFactory
import org.maplibre.android.style.layers.SymbolLayer
import org.maplibre.android.style.sources.GeoJsonSource
import org.maplibre.geojson.Feature
import org.maplibre.geojson.LineString
import org.maplibre.geojson.Point
import kotlin.math.*

object MapLibreService {

    fun init(context: Context) {
        MapLibre.getInstance(context)
    }

    fun applyStyle(map: MapLibreMap, onStyleLoaded: (Style) -> Unit) {
        map.setStyle(
            Style.Builder().fromUri("https://tiles.openfreemap.org/styles/liberty"),
            onStyleLoaded
        )
    }

    @SuppressLint("MissingPermission")
    fun enableLocationComponent(context: Context, map: MapLibreMap, style: Style): LocationComponent {
        val options = LocationComponentOptions.builder(context)
            .pulseEnabled(true)
            .pulseColor("#2196F3".toColorInt())
            .foregroundTintColor("#1565C0".toColorInt())
            .accuracyColor("#2196F3".toColorInt())
            .gpsDrawable(R.drawable.car_ico)
            .build()

        val activationOptions = LocationComponentActivationOptions
            .builder(context, style)
            .locationComponentOptions(options)
            .useDefaultLocationEngine(false) // DÉSACTIVÉ ICI
            .build()

        return map.locationComponent.apply {
            activateLocationComponent(activationOptions)
            isLocationComponentEnabled = true
            renderMode = RenderMode.NORMAL
            setCameraMode(
                CameraMode.TRACKING_GPS,
                2000L,
                15.0,
                null,
                null,
                null
            )
        }
    }

    fun stopTracking(map: MapLibreMap) {
        map.locationComponent.cameraMode = CameraMode.NONE
    }

    fun resumeTracking(map: MapLibreMap) {
        map.locationComponent.cameraMode = CameraMode.TRACKING
    }

    fun moveTo(map: MapLibreMap, lat: Double, lon: Double, zoom: Double = 15.0) {
        map.animateCamera(CameraUpdateFactory.newLatLngZoom(LatLng(lat, lon), zoom))
    }

    fun zoomIn(map: MapLibreMap) {
        map.animateCamera(CameraUpdateFactory.zoomIn())
    }

    fun zoomOut(map: MapLibreMap) {
        map.animateCamera(CameraUpdateFactory.zoomOut())
    }

    fun drawRoute(map: MapLibreMap, style: Style, coordinates: List<List<Double>>) {
        val points = coordinates.map { Point.fromLngLat(it[0], it[1]) }

        if (style.getSource("route-done-source") == null) {
            style.addSource(GeoJsonSource("route-done-source"))
            style.addLayerBelow(
                LineLayer("route-done-layer", "route-done-source").apply {
                    setProperties(
                        PropertyFactory.lineColor("#9E9E9E"),
                        PropertyFactory.lineWidth(5f),
                        PropertyFactory.lineCap(Property.LINE_CAP_ROUND),
                        PropertyFactory.lineJoin(Property.LINE_JOIN_ROUND)
                    )
                },
                "mapbox-location-background-layer"
            )
        }

        val remainingFeature = Feature.fromGeometry(LineString.fromLngLats(points))
        val existingRemaining = style.getSource("route-remaining-source")
        if (existingRemaining != null) {
            (existingRemaining as GeoJsonSource).setGeoJson(remainingFeature)
        } else {
            style.addSource(GeoJsonSource("route-remaining-source", remainingFeature))
            style.addLayerBelow(
                LineLayer("route-remaining-layer", "route-remaining-source").apply {
                    setProperties(
                        PropertyFactory.lineColor("#1565C0"),
                        PropertyFactory.lineWidth(5f),
                        PropertyFactory.lineCap(Property.LINE_CAP_ROUND),
                        PropertyFactory.lineJoin(Property.LINE_JOIN_ROUND)
                    )
                },
                "mapbox-location-background-layer"
            )
        }

        map.locationComponent.setCameraMode(
            CameraMode.TRACKING_GPS,
            1000L, 15.0, null, null, null
        )
    }

    fun updateRouteProgress(
        style: Style,
        allCoordinates: List<List<Double>>,
        userLat: Double,
        userLon: Double
    ) {
        if (allCoordinates.size < 2) return

        val points = allCoordinates.map { Point.fromLngLat(it[0], it[1]) }

        var bestSegIdx = 0
        var bestDist = Double.MAX_VALUE
        var bestProjected = points[0]

        for (i in 0 until points.size - 1) {
            val ax = points[i].longitude();  val ay = points[i].latitude()
            val bx = points[i+1].longitude(); val by = points[i+1].latitude()
            val dx = bx - ax; val dy = by - ay
            val lenSq = dx * dx + dy * dy
            if (lenSq == 0.0) continue

            val t = (((userLon - ax) * dx + (userLat - ay) * dy) / lenSq).coerceIn(0.0, 1.0)
            val projLon = ax + t * dx
            val projLat = ay + t * dy
            val dist = haversineMeters(userLat, userLon, projLat, projLon)

            if (dist < bestDist) {
                bestDist = dist
                bestSegIdx = i
                bestProjected = Point.fromLngLat(projLon, projLat)
            }
        }

        val donePoints = points.subList(0, bestSegIdx + 1) + bestProjected
        val remainingPoints = listOf(bestProjected) + points.subList(bestSegIdx + 1, points.size)

        val doneSource      = style.getSource("route-done-source")      as? GeoJsonSource
        val remainingSource = style.getSource("route-remaining-source") as? GeoJsonSource

        if (donePoints.size >= 2) {
            doneSource?.setGeoJson(Feature.fromGeometry(LineString.fromLngLats(donePoints)))
        }
        if (remainingPoints.size >= 2) {
            remainingSource?.setGeoJson(Feature.fromGeometry(LineString.fromLngLats(remainingPoints)))
        }
    }

    fun addMarker(context: Context, map: MapLibreMap, style: Style, lat: Double, lon: Double) {
        if (style.getImage("marker-icon") == null) {
            val bitmap = BitmapFactory.decodeResource(
                context.resources,
                android.R.drawable.ic_menu_mylocation
            )
            style.addImage("marker-icon", bitmap)
        }

        val existing = style.getSource("marker-source")
        if (existing != null) {
            (existing as GeoJsonSource).setGeoJson(Feature.fromGeometry(Point.fromLngLat(lon, lat)))
        } else {
            style.addSource(GeoJsonSource("marker-source", Feature.fromGeometry(Point.fromLngLat(lon, lat))))
            style.addLayer(SymbolLayer("marker-layer", "marker-source").apply {
                setProperties(
                    PropertyFactory.iconImage("marker-icon"),
                    PropertyFactory.iconSize(1.5f)
                )
            })
        }
    }

    private fun haversineMeters(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
        val R = 6371000.0
        val dLat = Math.toRadians(lat2 - lat1)
        val dLon = Math.toRadians(lon2 - lon1)
        val a = sin(dLat / 2).pow(2) +
                cos(Math.toRadians(lat1)) * cos(Math.toRadians(lat2)) * sin(dLon / 2).pow(2)
        return R * 2 * atan2(sqrt(a), sqrt(1 - a))
    }
}