package com.example.osm_map.map

data class LocationPoint(val lat: Double, val lon: Double)

data class DirectionsBody(
    val coordinates: List<List<Double>>,
    val instructions: Boolean = true,
    val language: String = "en",       // instructions en français
    val maneuvers: Boolean = true      // bearing_before/after dans chaque step
)

data class GeoJsonRoute(val type: String = "FeatureCollection", val features: List<Feature>)
data class Feature(val type: String = "Feature", val geometry: Geometry)
data class Geometry(val type: String = "LineString", val coordinates: List<List<Double>>)

// Réponse route enrichie
data class RouteResponse(val features: List<RouteFeature>)
data class RouteFeature(
    val geometry: Geometry,
    val properties: RouteProperties
)
data class RouteProperties(
    val segments: List<Segment>,
    val summary: RouteSummary
)
data class RouteSummary(
    val distance: Double,  // mètres
    val duration: Double   // secondes
)
data class Segment(val steps: List<Step>)
data class Step(
    val instruction: String,
    val name: String,                   // nom de rue pur — "-" si inconnu
    val distance: Double,
    val duration: Double,
    val type: Int,                      // 0-13 voir instruction-types ORS
    val way_points: List<Int>,
    val exit_number: Int? = null,       // numéro de sortie rond-point (type 7 uniquement)
    val maneuver: Maneuver? = null      // présent si maneuvers=true dans la requête
)
data class Maneuver(
    val bearing_before: Int,            // azimut avant le virage (degrés)
    val bearing_after: Int,             // azimut après le virage (degrés)
    val location: List<Double>          // [lon, lat] du point de manœuvre
)

data class MatchResponse(val matchings: List<Feature>)