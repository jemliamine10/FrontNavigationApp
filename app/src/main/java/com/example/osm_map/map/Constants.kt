package com.example.osm_map.map


object Constants {
    // IP locale du PC sur le WiFi (Wi-Fi 2) — utilisée seulement en repli si
    // la découverte mDNS (ServiceDiscovery.kt) échoue. Cette IP change à
    // chaque reconnexion réseau ; la découverte automatique est la source
    // de vérité, ceci n'est qu'un filet de sécurité.
    const val SERVER_WS_URL = "ws://192.168.1.6:8000/ws/navigation"
}

