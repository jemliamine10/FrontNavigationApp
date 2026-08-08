package com.example.osm_map.gps

import android.util.Log
import java.util.Locale

data class GpsLocation(val latitude: Double, val longitude: Double)

class GpsManager(private val onLocation: (GpsLocation) -> Unit) {

    private val shellService = ShellService()
    private val port = "/dev/ttyAML6"

    fun start() {
        Thread {
            try {
                // 1. Configuration du port en mode raw
                shellService.execute(arrayOf("sh", "-c", "stty -F $port 115200 cs8 -cstopb -parenb raw -echo"))
                Thread.sleep(100)

                // 2. Séquence de configuration du modem
                shellService.execute(arrayOf("sh", "-c", "printf \"AT+CGPSURL=\\\"supl.google.com:7276\\\"\\r\\n\" > $port"))
                Thread.sleep(200)

                shellService.execute(arrayOf("sh", "-c", "printf \"AT+CGSOCKCONT=1,\\\"IP\\\",\\\"internet.ooredoo.tn\\\"\\r\\n\" > $port"))
                Thread.sleep(200)

                shellService.execute(arrayOf("sh", "-c", "printf \"AT+CGPSSSL=0\\r\\n\" > $port"))
                Thread.sleep(200)

                // Redémarrage propre du GPS
                shellService.execute(arrayOf("sh", "-c", "printf \"AT+CGPS=0\\r\\n\" > $port"))
                Thread.sleep(500)

                shellService.execute(arrayOf("sh", "-c", "printf \"AT+CGPS=1,2\\r\\n\" > $port"))
                Thread.sleep(500)

                // Activation du flux d'informations GPS
                shellService.execute(arrayOf("sh", "-c", "printf \"AT+CGPSINFO=1\\r\\n\" > $port"))
                Thread.sleep(200)

                // 3. Lecture du flux GPSINFO
                shellService.executeStreaming(arrayOf("sh", "-c", "cat $port")) { line ->
                    val trimmed = line.trim()
                    if (trimmed.isBlank()) return@executeStreaming
                    if (trimmed.contains("+cgpsinfo:", ignoreCase = true)) {
                        parseAndConvertGps(trimmed)?.let { onLocation(it) }
                        Log.d("GPS", "Flux GPS reçu: $trimmed")
                    }
                }
            } catch (e: Exception) {
                Log.e("GPS", "Erreur lors du démarrage du service GPS: ${e.message}")
            }
        }.start()
    }

    fun stop() {
        Thread {
            try {
                shellService.execute(arrayOf("sh", "-c", "printf \"AT+CGPS=0\\r\\n\" > $port"))
                shellService.stopAll()
            } catch (e: Exception) {
                Log.e("GPS", "Erreur lors de l'arrêt du service GPS: ${e.message}")
            }
        }.start()
    }

    private fun parseAndConvertGps(line: String): GpsLocation? {
        return try {
            val parts = line.substringAfter(":").trim().split(",").map { it.trim() }
            if (parts.size >= 4 && parts[0].isNotBlank() && parts[2].isNotBlank()) {
                val lat = convertToDecimal(parts[0], parts[1], isLatitude = true)
                val lon = convertToDecimal(parts[2], parts[3], isLatitude = false)
                GpsLocation(lat, lon)
            } else null
        } catch (e: Exception) {
            Log.e("GPS", "Erreur parsing: ${e.message}")
            null
        }
    }

    private fun convertToDecimal(raw: String, direction: String, isLatitude: Boolean): Double {
        val degreeLength = if (isLatitude) 2 else 3
        val degrees = raw.substring(0, degreeLength).toDouble()
        val minutes = raw.substring(degreeLength).toDouble()
        var decimal = degrees + (minutes / 60.0)
        if (direction.uppercase(Locale.ROOT) in listOf("S", "W")) decimal = -decimal
        return decimal
    }
}