package com.example.osm_map.websocket.data


data class Trip(
    val id: String,
    val name: String,
    val clientName: String,
    val address: String,
    val latitude: Double,
    val longitude: Double,
    val status: String,
    val packageInfo: String
)