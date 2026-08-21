package com.example.osm_map.websocket

object WSConstants {
    // IP locale du PC sur le WiFi (Wi-Fi 2 / 192.168.1.6), serveur IA sur le port 8001.
    // Remplace l'ancien tunnel ngrok, plus utile puisque téléphone et PC sont sur le même WiFi.
    const val WebsocketURL = "ws://192.168.1.6:8001/ws"
}