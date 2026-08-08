package com.example.osm_map.gps

import android.annotation.SuppressLint
import android.content.Context
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import com.google.android.gms.location.FusedLocationProviderClient
import com.google.android.gms.location.LocationCallback
import com.google.android.gms.location.LocationRequest
import com.google.android.gms.location.LocationResult
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.Priority

/**
 * Enveloppe GPS avec fallback (mission navigation manuelle, étape 2).
 *
 * Démarre en parallèle :
 *  - le GPS matériel SIM7600 via [GpsManager] (réutilisé TEL QUEL, aucun changement) ;
 *  - le GPS Android standard (FusedLocationProvider).
 *
 * Priorité au matériel : tant qu'il a émis une position il y a moins de
 * [HARDWARE_PRIORITY_MS], les positions Android sont ignorées. Sur un téléphone
 * non rooté (pas de /dev/ttyAML6), le matériel n'émet jamais → c'est le GPS
 * Android qui alimente l'app, sans aucune autre modification du code.
 */
class LocationProvider(
    private val context: Context,
    private val onLocation: (GpsLocation) -> Unit
) {
    companion object {
        private const val TAG = "LocationProvider"
        private const val HARDWARE_PRIORITY_MS = 10_000L
        private const val UPDATE_INTERVAL_MS = 1_000L

        /**
         * Précision maximale acceptée pour une position Android (mètres).
         * Les positions WiFi/réseau imprécises (indoor) sautent de plusieurs
         * dizaines/centaines de mètres → fausses détections hors-route (>30 m)
         * et recalculs d'itinéraire intempestifs. Le GPS matériel n'a jamais
         * ce problème, donc le filtre ne s'applique qu'au fallback Android.
         */
        private const val MAX_ACCURACY_M = 40f
    }

    @Volatile
    private var lastHardwareFixMs = 0L

    private val hardwareGps = GpsManager { loc ->
        if (lastHardwareFixMs == 0L) Log.i(TAG, "📡 GPS matériel SIM7600 actif — priorité au matériel")
        lastHardwareFixMs = SystemClock.elapsedRealtime()
        onLocation(loc)
    }

    private var fusedClient: FusedLocationProviderClient? = null

    private fun hardwareIsActive(): Boolean =
        lastHardwareFixMs != 0L &&
                SystemClock.elapsedRealtime() - lastHardwareFixMs < HARDWARE_PRIORITY_MS

    private val androidCallback = object : LocationCallback() {
        override fun onLocationResult(result: LocationResult) {
            if (hardwareIsActive()) return
            val loc = result.lastLocation ?: return
            if (loc.hasAccuracy() && loc.accuracy > MAX_ACCURACY_M) {
                Log.d(TAG, "Position Android ignorée (précision ${loc.accuracy.toInt()} m > ${MAX_ACCURACY_M.toInt()} m)")
                return
            }
            onLocation(GpsLocation(loc.latitude, loc.longitude))
        }
    }

    /** Nécessite la permission ACCESS_FINE_LOCATION déjà accordée. */
    @SuppressLint("MissingPermission")
    fun start() {
        hardwareGps.start()

        try {
            val client = LocationServices.getFusedLocationProviderClient(context)
            fusedClient = client

            val request = LocationRequest
                .Builder(Priority.PRIORITY_HIGH_ACCURACY, UPDATE_INTERVAL_MS)
                .build()
            client.requestLocationUpdates(request, androidCallback, Looper.getMainLooper())

            // Amorce immédiate avec la dernière position connue du système
            client.lastLocation.addOnSuccessListener { loc ->
                if (loc != null && !hardwareIsActive() &&
                    !(loc.hasAccuracy() && loc.accuracy > MAX_ACCURACY_M)
                ) {
                    onLocation(GpsLocation(loc.latitude, loc.longitude))
                }
            }
            Log.i(TAG, "GPS Android (fused) démarré en fallback")
        } catch (e: Exception) {
            Log.e(TAG, "GPS Android indisponible: ${e.message}")
        }
    }

    fun stop() {
        hardwareGps.stop()
        fusedClient?.removeLocationUpdates(androidCallback)
        fusedClient = null
    }
}
