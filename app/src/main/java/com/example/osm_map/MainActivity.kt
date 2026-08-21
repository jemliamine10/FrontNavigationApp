package com.example.osm_map

import android.Manifest
import android.content.Intent
import android.location.Location
import android.os.Build
import android.os.Bundle
import android.util.Log
import android.view.Gravity
import android.view.View
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import com.google.android.material.bottomnavigation.BottomNavigationView
import com.google.android.material.navigation.NavigationBarView
import org.maplibre.android.geometry.LatLng
import androidx.activity.OnBackPressedCallback
import androidx.annotation.RequiresApi
import androidx.annotation.RequiresPermission
import androidx.appcompat.app.AppCompatActivity
import com.example.osm_map.map.Constants
import com.example.osm_map.map.MapLibreService
import com.example.osm_map.ui.NavigationWidget
import com.example.osm_map.ui.PhotoCaptureActivity
import com.example.osm_map.ui.TripsListActivity
import com.example.osm_map.planning.DeliveryStatus
import com.example.osm_map.planning.PlanningManager
import com.example.osm_map.websocket.data.TripService
import com.example.osm_map.gps.LocationProvider
import android.content.pm.PackageManager
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import com.example.osm_map.websocket.*
import org.maplibre.android.gestures.MoveGestureDetector
import org.maplibre.android.location.modes.CameraMode
import org.maplibre.android.maps.MapLibreMap
import org.maplibre.android.maps.MapView
import org.maplibre.android.maps.Style
import org.maplibre.android.location.modes.RenderMode

class MainActivity : AppCompatActivity() {

    private lateinit var frameLayout: FrameLayout
    private lateinit var mapView: MapView
    private lateinit var navigationWidget: NavigationWidget
    private lateinit var wsClient: NavigationWebSocketClient

    private var isNavigationActive = false
    private var currentRouteCoords: List<List<Double>>? = null

    private var lastKnownPosition: Location? = null
    private var currentDestination: Location? = null
    private var currentStyle: Style? = null
    private var currentMap: MapLibreMap? = null

    private var currentTripId: String? = null

    /** Trip en cours de confirmation d'arrivée (dialogue manuel OU flux photo serveur IA). */
    private var currentArrivalTripId: String? = null

    /** Empêche d'envoyer confirm_delivery deux fois pour le même trip (dialogue + serveur IA). */
    private val resolvedTripIds = mutableSetOf<String>()

    /** Livraison en cours de saisie, en attente d'un toucher sur la carte pour être placée. */
    private data class PendingDelivery(
        val name: String,
        val clientName: String,
        val address: String,
        val packageInfo: String
    )
    private var pendingDelivery: PendingDelivery? = null

    // GPS avec fallback : matériel SIM7600 prioritaire, sinon GPS Android (étape 2)
    private val locationProvider = LocationProvider(this) { location ->
        val loc = Location("sim7600").apply {
            latitude = location.latitude
            longitude = location.longitude
            time = System.currentTimeMillis()
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.JELLY_BEAN_MR1) {
                elapsedRealtimeNanos = android.os.SystemClock.elapsedRealtimeNanos()
            }
        }
        lastKnownPosition = loc

        runOnUiThread {
            val map = currentMap
            // Sécurité : On injecte uniquement si le composant de localisation de la carte est prêt
            if (map != null && map.locationComponent.isLocationComponentActivated) {
                map.locationComponent.forceLocationUpdate(loc)
            }

            // Envoyer la mise à jour GPS au serveur si connecté
            if (wsClient.isConnected) {
                val isoTimestamp = java.text.SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", java.util.Locale.US)
                    .format(java.util.Date(loc.time))
                wsClient.send(GpsUpdateMessage(
                    latitude = location.latitude,
                    longitude = location.longitude,
                    timestamp = isoTimestamp
                ))
            }

            // Progression visuelle locale du tracé si navigation active
            val style = currentStyle
            val coords = currentRouteCoords
            if (style != null && coords != null && isNavigationActive) {
                MapLibreService.updateRouteProgress(style, coords, location.latitude, location.longitude)
            }
        }
    }

    private val backCallback = object : OnBackPressedCallback(true) {
        override fun handleOnBackPressed() { finishAffinity() }
    }

    @RequiresApi(Build.VERSION_CODES.O)
    @RequiresPermission(Manifest.permission.ACCESS_FINE_LOCATION)
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        onBackPressedDispatcher.addCallback(this, backCallback)

        PlanningManager.init(this)
        MapLibreService.init(this)

        mapView = MapView(this)
        navigationWidget = NavigationWidget(this).apply { visibility = View.GONE }

        // Initialisation du client WebSocket vers le serveur FastAPI Python
        wsClient = NavigationWebSocketClient(Constants.SERVER_WS_URL).apply {
            listener = object : NavigationWebSocketClient.ServerMessageListener {
                override fun onConnected() {
                    runOnUiThread {
                        Toast.makeText(this@MainActivity, "Connecté au serveur de navigation", Toast.LENGTH_SHORT).show()
                        syncPlanningWithServer()
                    }
                }

                override fun onDisconnected() {
                    runOnUiThread {
                        Toast.makeText(this@MainActivity, "Connexion serveur perdue — Reconnexion...", Toast.LENGTH_SHORT).show()
                    }
                }

                override fun onReconnecting(attempt: Int) {
                    runOnUiThread {
                        Log.d("MAIN", "Reconnexion WebSocket, tentative #$attempt")
                    }
                }

                override fun onMapState(response: MapStateResponse) {
                    runOnUiThread {
                        handleMapState(response)
                    }
                }

                override fun onRoute(response: RouteResponse) {
                    runOnUiThread {
                        handleRoute(response.geometry.coordinates, response.destination_name)
                    }
                }

                override fun onNavigationUpdate(response: NavigationUpdateResponse) {
                    runOnUiThread {
                        handleNavigationUpdate(response)
                    }
                }

                override fun onArrival(response: ArrivalResponse) {
                    runOnUiThread {
                        handleArrival(response)
                    }
                }

                override fun onRouteRecalculated(response: RouteRecalculatedResponse) {
                    runOnUiThread {
                        handleRouteRecalculated(response)
                    }
                }

                override fun onTourComplete() {
                    runOnUiThread {
                        handleTourComplete()
                    }
                }

                override fun onNavigationStopped() {
                    runOnUiThread {
                        handleNavigationStopped()
                    }
                }

                override fun onError(response: ErrorResponse) {
                    runOnUiThread {
                        Toast.makeText(this@MainActivity, "Erreur serveur [${response.code}] : ${response.message}", Toast.LENGTH_LONG).show()
                    }
                }
            }
        }
        wsClient.connect()

        // ── Serveur IA (auth vocale / appels / preuve de livraison) ──────
        // La connexion WebSocket vers le serveur IA (wss://.../ws) est déjà
        // ouverte et authentifiée par LoginActivity avant d'arriver ici.
        // MainActivity se contente de brancher les callbacks pour la suite
        // de la session (photo de livraison, confirmation, etc.).
        WebSocketAudioService.initAudioManager(this)
        setupDeliveryActionCallbacks()

        // Les livraisons peuvent maintenant arriver de deux sources : saisie
        // manuelle sur la carte (PlanningManager) OU notification vocale du
        // serveur IA (TripService.parseTripsNotification). Dans les deux cas
        // on persiste localement et on pousse la liste au serveur de
        // navigation pour qu'il connaisse les destinations à jour.
        TripService.onTripsUpdated = {
            PlanningManager.persistCurrent()
            syncPlanningWithServer()
        }

        frameLayout = FrameLayout(this).apply {
            addView(mapView)
            addView(navigationWidget, FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT,
                FrameLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                gravity = Gravity.TOP or Gravity.START
                topMargin = 48
                leftMargin = 48
            })
        }

        // Menu en bas
        val bottomNav = BottomNavigationView(this).apply {
            inflateMenu(R.menu.bottom_menu)
            labelVisibilityMode = NavigationBarView.LABEL_VISIBILITY_LABELED
            setOnItemSelectedListener { item ->
                onMenuItemClicked(item.itemId)
                false // pas de sélection persistante : ce sont des actions
            }
        }

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(frameLayout, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f
            ))
            addView(bottomNav, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ))
        }

        setContentView(root)
        mapView.onCreate(savedInstanceState)

        if (hasLocationPermission()) {
            locationProvider.start()
        } else {
            ActivityCompat.requestPermissions(
                this,
                arrayOf(
                    Manifest.permission.ACCESS_FINE_LOCATION,
                    Manifest.permission.ACCESS_COARSE_LOCATION
                ),
                LOCATION_PERMISSION_REQUEST
            )
        }
        initMap(savedInstanceState)
    }

    // ----------------------------------------------------------------
    // Permissions
    // ----------------------------------------------------------------

    private fun hasLocationPermission() =
        ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION) ==
                PackageManager.PERMISSION_GRANTED

    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<out String>,
        grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == LOCATION_PERMISSION_REQUEST &&
            grantResults.firstOrNull() == PackageManager.PERMISSION_GRANTED
        ) {
            locationProvider.start()
        }
    }

    // ----------------------------------------------------------------
    // Menu bas
    // ----------------------------------------------------------------

    private fun onMenuItemClicked(itemId: Int) {
        when (itemId) {
            R.id.menu_add_delivery     -> showAddDeliveryDialog()
            R.id.menu_order_deliveries -> startActivity(
                android.content.Intent(this, com.example.osm_map.ui.OrderDeliveriesActivity::class.java)
            )
            R.id.menu_start_navigation -> onStartNavigationClicked()
            R.id.menu_stop_navigation  -> onStopNavigationClicked()
            R.id.menu_plannings        -> showPlanningsDialog()
        }
    }

    // ----------------------------------------------------------------
    // Add delivery (formulaire puis placement par toucher sur la carte)
    // ----------------------------------------------------------------

    private fun showAddDeliveryDialog() {
        val padding = (16 * resources.displayMetrics.density).toInt()

        val inputName    = EditText(this).apply { hint = "Nom du colis" }
        val inputClient  = EditText(this).apply { hint = "Client" }
        val inputAddress = EditText(this).apply { hint = "Adresse" }
        val inputPackage = EditText(this).apply { hint = "Info colis (ex. fragile)" }

        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(padding, padding / 2, padding, 0)
            addView(inputName)
            addView(inputClient)
            addView(inputAddress)
            addView(inputPackage)
        }

        AlertDialog.Builder(this)
            .setTitle("Add delivery")
            .setView(container)
            .setPositiveButton("Choisir la position sur la carte") { _, _ ->
                val name = inputName.text.toString().trim()
                if (name.isBlank()) {
                    Toast.makeText(this, "Le nom du colis est obligatoire", Toast.LENGTH_SHORT).show()
                    return@setPositiveButton
                }
                pendingDelivery = PendingDelivery(
                    name        = name,
                    clientName  = inputClient.text.toString().trim(),
                    address     = inputAddress.text.toString().trim(),
                    packageInfo = inputPackage.text.toString().trim()
                )
                Toast.makeText(this, "Touchez la carte pour placer la livraison", Toast.LENGTH_LONG).show()
            }
            .setNegativeButton("Annuler", null)
            .show()
    }

    private fun confirmDeliveryPlacement(pending: PendingDelivery, latLng: LatLng) {
        val position = "%.5f, %.5f".format(latLng.latitude, latLng.longitude)
        AlertDialog.Builder(this)
            .setTitle("Placer la livraison ici ?")
            .setMessage("« ${pending.name} »\nPosition : $position")
            .setPositiveButton("Ajouter") { _, _ ->
                val trip = PlanningManager.addDelivery(
                    name        = pending.name,
                    clientName  = pending.clientName,
                    address     = pending.address,
                    packageInfo = pending.packageInfo,
                    latitude    = latLng.latitude,
                    longitude   = latLng.longitude
                )
                pendingDelivery = null

                // Ajouter au serveur
                if (wsClient.isConnected) {
                    wsClient.send(AddDestinationMessage(
                        name = trip.name,
                        latitude = trip.latitude,
                        longitude = trip.longitude
                    ))
                }

                val map = currentMap; val style = currentStyle
                if (map != null && style != null) {
                    MapLibreService.addMarker(this, map, style, latLng.latitude, latLng.longitude)
                }
                Toast.makeText(this, "Livraison ajoutée au planning", Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton("Repositionner", null) // pendingDelivery conservé : re-toucher la carte
            .setNeutralButton("Annuler la livraison") { _, _ ->
                pendingDelivery = null
                Toast.makeText(this, "Ajout annulé", Toast.LENGTH_SHORT).show()
            }
            .show()
    }

    // ----------------------------------------------------------------
    // Callbacks WebSocket
    // ----------------------------------------------------------------

    private fun syncPlanningWithServer() {
        if (!wsClient.isConnected) return
        wsClient.send(ClearDestinationsMessage())
        val trips = TripService.trips
        trips.forEach { trip ->
            wsClient.send(AddDestinationMessage(
                name = trip.name,
                latitude = trip.latitude,
                longitude = trip.longitude
            ))
        }
    }

    private fun handleMapState(response: MapStateResponse) {
        val map = currentMap
        val style = currentStyle
        if (map != null && style != null) {
            // Dessiner toutes les destinations reçues du serveur
            response.destinations.forEach { dest ->
                MapLibreService.addMarker(this, map, style, dest.latitude, dest.longitude)
            }
        }

        // Synchroniser les statuts locaux
        response.destinations.forEach { dest ->
            val localStatus = when (dest.status) {
                "delivered" -> DeliveryStatus.SUCCEEDED
                "failed" -> DeliveryStatus.FAILED
                else -> DeliveryStatus.PLANIFIED
            }
            val localTrip = TripService.trips.find {
                it.name == dest.name || (Math.abs(it.latitude - dest.latitude) < 0.0001 && Math.abs(it.longitude - dest.longitude) < 0.0001)
            }
            if (localTrip != null && localTrip.status != localStatus) {
                PlanningManager.setStatus(localTrip.id, localStatus)
            }
        }
    }

    private fun handleRoute(coordinates: List<List<Double>>, destinationName: String) {
        val map = currentMap
        val style = currentStyle
        if (map != null && style != null) {
            currentRouteCoords = coordinates
            isNavigationActive = true
            MapLibreService.drawRoute(map, style, coordinates)
            navigationWidget.visibility = View.VISIBLE
            Log.d("MAIN", "Route tracée vers $destinationName")
        }
    }

    private fun handleNavigationUpdate(response: NavigationUpdateResponse) {
        val eta = formatEta(response.remaining_duration_s.toInt())

        // Mise à jour du widget de guidage
        navigationWidget.update(
            type = getManeuverTypeInt(response.next_maneuver),
            distanceM = response.distance_to_maneuver_m,
            streetName = response.instruction,
            instruction = response.instruction,
            eta = eta,
            exitNumber = null
        )

        // Déplacement et orientation de la caméra MapLibre
        val map = currentMap
        val style = currentStyle
        val pos = response.matched_position
        if (map != null && style != null && pos != null) {
            val matchedLoc = Location("matched").apply {
                latitude = pos.latitude
                longitude = pos.longitude
                bearing = response.bearing.toFloat()
                time = System.currentTimeMillis()
            }
            map.locationComponent.forceLocationUpdate(matchedLoc)

            // Mettre à jour la polyligne de progression
            currentRouteCoords?.let { coords ->
                MapLibreService.updateRouteProgress(style, coords, pos.latitude, pos.longitude)
            }
        }
    }

    private fun handleArrival(response: ArrivalResponse) {
        navigationWidget.visibility = View.GONE
        isNavigationActive = false
        currentDestination = null

        val trip = TripService.trips.getOrNull(response.destination_index)
        val tripId = trip?.id ?: "del_${System.currentTimeMillis()}"
        currentArrivalTripId = tripId

        // Notifier le serveur IA de l'arrivée (protocole vocal : il peut
        // demander une preuve photo via DeliveryActionService.onAskPhoto,
        // en parallèle du dialogue manuel ci-dessous).
        DeliveryActionService.sendArrived()

        showDeliveryResultDialog(tripId)
    }

    /**
     * Point unique de résolution d'une livraison (réussie/échouée), que la
     * confirmation vienne du dialogue manuel ou du flux photo du serveur IA.
     * `resolvedTripIds` évite d'envoyer confirm_delivery deux fois si les
     * deux chemins aboutissent pour le même trip.
     */
    private fun resolveDelivery(tripId: String, success: Boolean) {
        if (!resolvedTripIds.add(tripId)) return
        PlanningManager.setStatus(tripId, if (success) DeliveryStatus.SUCCEEDED else DeliveryStatus.FAILED)
        wsClient.send(ConfirmDeliveryMessage(success = success))
        if (currentArrivalTripId == tripId) currentArrivalTripId = null
    }

    private fun setupDeliveryActionCallbacks() {
        // Le serveur IA demande une preuve de livraison (mode=delivery_confirmation
        // puis ask_photo_event) : ouvrir l'appareil photo.
        DeliveryActionService.onAskPhoto = {
            runOnUiThread {
                val trip = currentArrivalTripId?.let { TripService.getById(it) }
                startActivity(Intent(this, PhotoCaptureActivity::class.java).apply {
                    putExtra("address", trip?.address ?: trip?.name)
                })
            }
        }

        // Résultat renvoyé par le serveur IA après analyse de la photo.
        DeliveryActionService.onDeliveryConfirmationDone = { success, reason ->
            runOnUiThread {
                val tripId = currentArrivalTripId
                if (tripId != null) {
                    resolveDelivery(tripId, success)
                }
                val msg = if (success) "Livraison confirmée par le serveur IA"
                          else "Livraison refusée : ${reason ?: "raison inconnue"}"
                Toast.makeText(this, msg, Toast.LENGTH_LONG).show()
            }
        }

        // Le serveur IA peut aussi proposer d'afficher la liste des livraisons.
        DeliveryActionService.onShowDeliveriesList = {
            runOnUiThread { startActivity(Intent(this, TripsListActivity::class.java)) }
        }

        // ── Commandes vocales de pilotage de la navigation (external_control) ──
        // Sans ce branchement, le serveur IA analyse bien les commandes vocales
        // ("démarre la navigation", "arrête", "recentre"...) mais rien ne se
        // passe côté carte : ces callbacks restaient à null.

        // "Démarre la navigation" — même logique que le bouton du menu.
        // Le tripId éventuellement précisé par la voix n'est pas encore utilisé
        // pour cibler une livraison précise : on démarre simplement la prochaine
        // livraison planifiée, comme le fait le bouton manuel.
        DeliveryActionService.onStartNavigation = { tripId ->
            runOnUiThread {
                Log.d("MAIN", "🎙️ Commande vocale: START_NAVIGATION (tripId='$tripId')")
                onStartNavigationClicked()
            }
        }

        // "Arrête la navigation" — même logique que le bouton du menu.
        DeliveryActionService.onStopNavigation = {
            runOnUiThread {
                Log.d("MAIN", "🎙️ Commande vocale: STOP_NAVIGATION")
                onStopNavigationClicked()
            }
        }

        // "Recentre la carte" — recolle la caméra sur la position GPS courante.
        DeliveryActionService.onRecenter = {
            runOnUiThread {
                Log.d("MAIN", "🎙️ Commande vocale: RECENTER")
                currentMap?.let { MapLibreService.resumeTracking(it) }
            }
        }

        // "Marque comme livré / échoué" — même point de résolution unique que
        // le dialogue manuel et le flux photo serveur IA.
        DeliveryActionService.onMarkDelivered = { tripId ->
            runOnUiThread {
                Log.d("MAIN", "🎙️ Commande vocale: MARK_DELIVERED (tripId='$tripId')")
                resolveDelivery(tripId, success = true)
            }
        }
        DeliveryActionService.onMarkFailed = { tripId ->
            runOnUiThread {
                Log.d("MAIN", "🎙️ Commande vocale: MARK_FAILED (tripId='$tripId')")
                resolveDelivery(tripId, success = false)
            }
        }
    }

    private fun handleRouteRecalculated(response: RouteRecalculatedResponse) {
        val map = currentMap
        val style = currentStyle
        if (map != null && style != null) {
            currentRouteCoords = response.geometry.coordinates
            MapLibreService.drawRoute(map, style, response.geometry.coordinates)
            Log.d("MAIN", "Recalcul d'itinéraire reçu : ${response.reason}")
        }
    }

    private fun handleTourComplete() {
        navigationWidget.visibility = View.GONE
        isNavigationActive = false
        currentDestination = null
        currentRouteCoords = null
        currentMap?.let { MapLibreService.stopTracking(it) }

        AlertDialog.Builder(this)
            .setTitle("Fin du planning")
            .setMessage("Toutes les livraisons du planning ont été traitées.")
            .setCancelable(false)
            .setPositiveButton("OK", null)
            .show()
    }

    private fun handleNavigationStopped() {
        navigationWidget.visibility = View.GONE
        isNavigationActive = false
        currentDestination = null
        currentRouteCoords = null
        currentMap?.let { MapLibreService.stopTracking(it) }
        Toast.makeText(this, "Navigation en pause", Toast.LENGTH_SHORT).show()
    }

    private fun getManeuverTypeInt(maneuver: String): Int = when (maneuver.lowercase()) {
        "turn-left" -> 0
        "turn-right" -> 1
        "turn-sharp-left" -> 2
        "turn-sharp-right" -> 3
        "turn-slight-left" -> 4
        "turn-slight-right" -> 5
        "straight" -> 6
        "roundabout", "rotary" -> 7
        "arrive" -> 10
        "depart" -> 11
        "keep-left", "stay-left" -> 12
        "keep-right", "stay-right" -> 13
        else -> 6
    }

    private fun formatEta(seconds: Int): String {
        return if (seconds >= 3600)
            "${seconds / 3600}h${(seconds % 3600) / 60}min"
        else
            "${seconds / 60} min"
    }

    // ----------------------------------------------------------------
    // Navigation
    // ----------------------------------------------------------------

    private fun onStartNavigationClicked() {
        if (!wsClient.isConnected) {
            Toast.makeText(this, "Non connecté au serveur", Toast.LENGTH_SHORT).show()
            return
        }

        if (isNavigationActive) {
            val map = currentMap
            val style = currentStyle
            val coords = currentRouteCoords
            if (map != null && style != null && coords != null) {
                MapLibreService.drawRoute(map, style, coords)
                navigationWidget.visibility = View.VISIBLE
            }
            return
        }

        val next = PlanningManager.nextPlanified()
        if (next == null) {
            Toast.makeText(this, "Aucune livraison planifiée dans le planning", Toast.LENGTH_SHORT).show()
            return
        }

        // Pousser et synchroniser le planning courant avec le serveur avant de démarrer
        syncPlanningWithServer()

        wsClient.send(StartNavigationMessage())
    }

    private fun onStopNavigationClicked() {
        if (!wsClient.isConnected) {
            Toast.makeText(this, "Non connecté au serveur", Toast.LENGTH_SHORT).show()
            return
        }
        wsClient.send(StopNavigationMessage())
    }

    private fun showDeliveryResultDialog(tripId: String) {
        val trip = TripService.getById(tripId)
        val label = trip?.name?.ifBlank { tripId } ?: tripId
        val detail = buildString {
            append("Livraison « $label »")
            if (!trip?.clientName.isNullOrBlank()) append("\nClient : ${trip?.clientName}")
            append("\n\nLa livraison est-elle réussie ?")
        }
        AlertDialog.Builder(this)
            .setTitle("Arrivée à destination")
            .setMessage(detail)
            .setCancelable(false)
            .setPositiveButton("Réussie") { _, _ ->
                resolveDelivery(tripId, success = true)
            }
            .setNegativeButton("Échouée") { _, _ ->
                resolveDelivery(tripId, success = false)
            }
            .show()
    }

    // ----------------------------------------------------------------
    // Menu Plannings (historique + nouveau planning)
    // ----------------------------------------------------------------

    private fun showPlanningsDialog() {
        val plannings = PlanningManager.listPlannings()
        val labels = plannings
            .map { "${it.name} — ${it.tripCount} livraison(s)" }
            .toMutableList()
        labels.add("➕ Nouveau planning")

        AlertDialog.Builder(this)
            .setTitle("Plannings")
            .setItems(labels.toTypedArray()) { _, which ->
                if (which == plannings.size) {
                    stopNavigationIfActive()
                    PlanningManager.createNewPlanning()
                    syncPlanningWithServer()
                    Toast.makeText(this, "Nouveau planning créé", Toast.LENGTH_SHORT).show()
                } else {
                    showPlanningActionsDialog(plannings[which])
                }
            }
            .setNegativeButton("Fermer", null)
            .show()
    }

    private fun showPlanningActionsDialog(planning: com.example.osm_map.planning.PlanningMeta) {
        AlertDialog.Builder(this)
            .setTitle(planning.name)
            .setItems(arrayOf(
                "Charger (statuts remis à « planifiée »)",
                "Supprimer ce planning"
            )) { _, action ->
                when (action) {
                    0 -> {
                        stopNavigationIfActive()
                        if (PlanningManager.loadPlanning(planning.id)) {
                            syncPlanningWithServer()
                            Toast.makeText(this, "Planning chargé — statuts remis à « planifiée »", Toast.LENGTH_LONG).show()
                        } else {
                            Toast.makeText(this, "Impossible de charger ce planning", Toast.LENGTH_SHORT).show()
                        }
                    }
                    1 -> {
                        AlertDialog.Builder(this)
                            .setTitle("Supprimer ce planning ?")
                            .setMessage("« ${planning.name} » (${planning.tripCount} livraison(s)) sera définitivement supprimé.")
                            .setPositiveButton("Supprimer") { _, _ ->
                                if (PlanningManager.deletePlanning(planning.id)) {
                                    syncPlanningWithServer()
                                    Toast.makeText(this, "Planning supprimé", Toast.LENGTH_SHORT).show()
                                } else {
                                    Toast.makeText(this, "Suppression impossible", Toast.LENGTH_SHORT).show()
                                }
                            }
                            .setNegativeButton("Annuler", null)
                            .show()
                    }
                }
            }
            .setNegativeButton("Annuler", null)
            .show()
    }

    private fun stopNavigationIfActive() {
        if (!isNavigationActive) return
        wsClient.send(StopNavigationMessage())
        navigationWidget.visibility = View.GONE
        isNavigationActive = false
        currentDestination = null
        currentRouteCoords = null
    }

    // ----------------------------------------------------------------
    // Map
    // ----------------------------------------------------------------

    private fun initMap(savedInstanceState: Bundle?) {
        mapView.setMaximumFps(60)

        mapView.getMapAsync { map ->
            currentMap = map
            MapLibreService.applyStyle(map) { style ->
                currentStyle = style
                MapLibreService.enableLocationComponent(this, map, style)

                map.addOnMoveListener(object : MapLibreMap.OnMoveListener {
                    override fun onMoveBegin(detector: MoveGestureDetector) {}
                    override fun onMove(detector: MoveGestureDetector) {}
                    override fun onMoveEnd(detector: MoveGestureDetector) {
                        if (isNavigationActive)
                            map.locationComponent.cameraMode = CameraMode.TRACKING_GPS
                    }
                })

                // Toucher la carte = uniquement placer une livraison en attente.
                map.addOnMapClickListener { latLng ->
                    val pending = pendingDelivery ?: return@addOnMapClickListener false
                    confirmDeliveryPlacement(pending, latLng)
                    true
                }
            }
        }
    }

    // ----------------------------------------------------------------
    // Lifecycle
    // ----------------------------------------------------------------

    override fun onStart() {
        super.onStart()
        mapView.onStart()
    }

    override fun onResume() {
        super.onResume()
        mapView.onResume()
        if (hasLocationPermission()) {
            locationProvider.start()
        }
    }

    override fun onPause() {
        super.onPause()
        mapView.onPause()
        locationProvider.stop()
    }

    override fun onStop() {
        super.onStop()
        mapView.onStop()
    }

    override fun onLowMemory() {
        super.onLowMemory()
        mapView.onLowMemory()
    }

    override fun onDestroy() {
        super.onDestroy()
        wsClient.destroy()
        mapView.onDestroy()

        // Fin de session côté serveur IA (l'app se ferme réellement ici,
        // MainActivity n'a pas d'intent-filter donc pas de recréation externe).
        TripService.onTripsUpdated = null
        DeliveryActionService.reset()
        CallForegroundService.stop(this)
        AuthService.reset()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        mapView.onSaveInstanceState(outState)
    }

    companion object {
        private const val LOCATION_PERMISSION_REQUEST = 1001
    }
}
