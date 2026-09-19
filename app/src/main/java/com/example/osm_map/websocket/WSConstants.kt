package com.example.osm_map.websocket

object WSConstants {
    // IP locale du PC sur le WiFi (Wi-Fi 2), serveur IA sur le port 8001 —
    // utilisée seulement en repli si la découverte mDNS (ServiceDiscovery.kt)
    // échoue. Cette IP change à chaque reconnexion réseau ; la découverte
    // automatique est la source de vérité, ceci n'est qu'un filet de sécurité.
    const val WebsocketURL = "ws://192.168.1.6:8001/ws"
}