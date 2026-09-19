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
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import org.maplibre.android.geometry.LatLng
import androidx.activity.OnBackPressedCallback
import androidx.annotation.RequiresApi
import androidx.annotation.RequiresPermission
import androidx.appcompat.app.AppCompatActivity
import com.example.osm_map.discovery.ServiceDiscovery
import com.example.osm_map.map.Constants
import com.example.osm_map.map.MapLibreService
import com.example.osm_map.ui.AssistantAvatarView
import com.example.osm_map.ui.CockpitActionBar
import com.example.osm_map.ui.CockpitToolRail
import com.example.osm_map.ui.NavigationWidget
import com.example.osm_map.ui.PhotoCaptureActivity
import com.example.osm_map.ui.TripsListActivity
import com.example.osm_map.ui.TurnByTurnSheet
import com.example.osm_map.planning.DeliveryStatus
import com.example.osm_map.planning.PlanningManager
import com.example.osm_map.websocket.data.TripService
import com.example.osm_map.gps.LocationProvider
import android.content.pm.PackageManager
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import com.example.osm_map.websocket.*
import org.json.JSONObject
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
    /**
     * Bloc ETA de la barre d'actions (ex-bandeau flottant autonome). Le nom
     * est conservé : c'est toujours le même élément, le "reste de la
     * tournée", simplement remonté de dp(10f) perdus dans le carré de
     * manoeuvre à 24sp dans la barre du bas. MainActivity garde une
     * référence directe parce qu'il pilote son apparition (showRouteRail).
     */
    private lateinit var tripSummaryBar: View
    private lateinit var assistantAvatar: AssistantAvatarView
    private lateinit var actionBar: CockpitActionBar
    private lateinit var toolRail: CockpitToolRail
    private lateinit var wsClient: NavigationWebSocketClient

    private var isNavigationActive = false
    private var currentRouteCoords: List<List<Double>>? = null

    /** Liste virage-par-virage du dernier itinéraire (re)calculé -- voir showTurnByTurnSheet(). */
    private var lastRouteSteps: List<RouteStepInfo> = emptyList()
    private var lastCurrentStepIndex: Int = 0
    private var turnByTurnSheet: TurnByTurnSheet? = null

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
            // (::wsClient.isInitialized : la connexion est établie de façon
            // asynchrone après découverte mDNS, un fix GPS peut arriver avant)
            if (::wsClient.isInitialized && wsClient.isConnected) {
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
        // Le bandeau de manoeuvre occupe maintenant toute la largeur en
        // haut de l'ecran (voir NavigationWidget) ; le bloc ETA a quitte ce
        // fichier pour CockpitActionBar, ou il dispose de la largeur
        // entiere et de 24sp au lieu des dp(10f) du carre precedent.
        // Taper le bandeau ouvre toujours la liste virage-par-virage
        // complete (voir showTurnByTurnSheet()).
        navigationWidget.setOnClickListener { showTurnByTurnSheet() }
        // Créé ici (tôt dans onCreate), pas plus bas près de son addView() --
        // le bloc de câblage WebSocketAudioService.onStateChanged/
        // onSpeakingChanged (quelques lignes plus bas) l'utilise déjà via
        // assistantAvatar.setConnected(...), et assistantAvatar est un
        // lateinit var : l'utiliser avant cette ligne plante avec
        // UninitializedPropertyAccessException. Même catégorie de bug que
        // celui déjà géré pour wsClient (::wsClient.isInitialized), mais
        // raté ici faute d'avoir vérifié l'ordre réel des lignes après
        // avoir ajouté les deux à des endroits différents du fichier.
        assistantAvatar = AssistantAvatarView(this)
        // Ancré dans le coin de la carte pendant la conduite : pas
        // d'ondulation/respiration continues (voir la note NHTSA dans
        // session_progress_notes.md), juste une lueur fixe et discrète.
        // Les anneaux d'écoute (setListening) restent disponibles pour un
        // vrai moment ponctuel plus tard (ex. confirmation de livraison)
        // mais ne sont pas encore branchés ici -- pas de signal clair
        // identifié pour "le micro écoute" à ce stade du flux, voir
        // AssistantAvatarView.setListening().
        assistantAvatar.setDocked(true)

        // Initialisation du client WebSocket vers le serveur FastAPI Python.
        // Découverte mDNS sur le WiFi local (évite l'IP codée en dur) ; si ça
        // échoue/expire (4s), on retombe sur Constants.SERVER_WS_URL.
        ServiceDiscovery.discoverWebSocketUrl(
            context = this,
            serviceType = "_navbackend._tcp.local.",
            timeoutMs = 7000L,
            fallbackUrl = Constants.SERVER_WS_URL
        ) { navServerUrl ->
        Log.i("MAIN", "Serveur de navigation : $navServerUrl")
        wsClient = NavigationWebSocketClient(navServerUrl).apply {
            listener = object : NavigationWebSocketClient.ServerMessageListener {
                override fun onConnected() {
                    runOnUiThread {
                        Toast.makeText(this@MainActivity, "Connected to the navigation server", Toast.LENGTH_SHORT).show()
                        syncPlanningWithServer()
                    }
                }

                override fun onDisconnected() {
                    runOnUiThread {
                        Toast.makeText(this@MainActivity, "Server connection lost — Reconnecting...", Toast.LENGTH_SHORT).show()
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
                        handleRoute(response)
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
                        Toast.makeText(this@MainActivity, "Server error [${response.code}]: ${response.message}", Toast.LENGTH_LONG).show()
                    }
                }
            }
        }
        wsClient.connect()
        } // fin callback ServiceDiscovery.discoverWebSocketUrl

        // ── Serveur IA (auth vocale / appels / preuve de livraison) ──────
        // La connexion WebSocket vers le serveur IA (wss://.../ws) est déjà
        // ouverte et authentifiée par LoginActivity avant d'arriver ici.
        // MainActivity se contente de brancher les callbacks pour la suite
        // de la session (photo de livraison, confirmation, etc.).
        WebSocketAudioService.initAudioManager(this)
        setupDeliveryActionCallbacks()

        // Avatar : reprend ici les mêmes callbacks que LoginActivity
        // (déjà libérés dans son onDestroy() au moment où MainActivity est
        // créée, puisque LoginActivity.finish() est appelé juste avant --
        // voir AuthService.onAuthSuccess). Couvre à la fois les réponses
        // de l'agent et le guidage vocal virage-par-virage, qui passent
        // tous les deux par le même tts_start/tts_end côté serveur.
        assistantAvatar.setConnected(WebSocketAudioService.isConnected)
        WebSocketAudioService.onStateChanged = { state ->
            runOnUiThread {
                assistantAvatar.setConnected(state == WebSocketAudioService.State.CONNECTED)
            }
        }
        WebSocketAudioService.onSpeakingChanged = { speaking ->
            runOnUiThread { assistantAvatar.setSpeaking(speaking) }
        }

        // Les livraisons peuvent maintenant arriver de deux sources : saisie
        // manuelle sur la carte (PlanningManager) OU notification vocale du
        // serveur IA (TripService.parseTripsNotification). Dans les deux cas
        // on persiste localement et on pousse la liste au serveur de
        // navigation pour qu'il connaisse les destinations à jour.
        TripService.onTripsUpdated = {
            PlanningManager.persistCurrent()
            syncPlanningWithServer()
        }

        val avatarSizePx = dp(64f)

        // ── Commandes flottantes ─────────────────────────────────────────
        // Les commandes ne prennent plus une rangee dediee SOUS la carte :
        // elles flottent dessus et la carte occupe toute la dalle. Elles
        // sont reparties en deux groupes parce que quatre cibles de 76dp
        // espacees de 23dp demandent 373dp de largeur utile alors que la
        // dalle cible en fait 384 au total (1080px @ 450dpi) -- voir la
        // note d'arithmetique en tete de CockpitToolRail.
        toolRail = CockpitToolRail(this).apply {
            onAddStop = { showAddDeliveryDialog() }
            onOpenDeliveries = {
                startActivity(Intent(this@MainActivity, TripsListActivity::class.java))
            }
            onOpenPlans = { showPlanningsDialog() }
        }
        actionBar = CockpitActionBar(this).apply {
            onToggleRoute = {
                if (isNavigationActive) onStopNavigationClicked() else onStartNavigationClicked()
            }
            onOpenDirections = { showTurnByTurnSheet() }
        }
        tripSummaryBar = actionBar.etaBlock

        // Pile basse : UNE colonne ancree en bas, plutot que trois vues
        // flottantes positionnees chacune par calcul de marges. Les ecarts
        // (23dp entre cibles tactiles) deviennent declaratifs, et surtout
        // l'orbe et la colonne d'outils remontent tout seuls quand la barre
        // grandit a l'apparition du bloc ETA -- avec des marges fixes, ils
        // se seraient fait recouvrir a ce moment precis.
        //
        // Les zones vides de cette pile ne volent pas les gestes : sans fond
        // ni listener, le toucher redescend sur la carte (ViewGroup essaie
        // les enfants du dessus vers le dessous, puis rend la main).
        val floatingRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.BOTTOM
            addView(toolRail, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ))
            addView(View(this@MainActivity), LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f
            ))
            // Coin oppose a la colonne d'outils, comme avant. Anime la
            // "bouche" pendant les reponses de l'agent ET le guidage vocal,
            // et joue l'anneau ponctuel a chaque nouvelle manoeuvre
            // (pulseManeuver, voir handleNavigationUpdate).
            addView(assistantAvatar, LinearLayout.LayoutParams(
                avatarSizePx, avatarSizePx
            ))
        }
        val bottomStack = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(floatingRow, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(23f) })
            addView(actionBar, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ))
        }

        frameLayout = FrameLayout(this).apply {
            addView(mapView)
            // Voile haut. Le fond de carte MapLibre est clair et ne peut pas
            // etre assombri ici (MapLibreService est marque intouchable dans
            // CLAUDE.md) : ce degrade donne au chrome pose par-dessus un fond
            // stable sur lequel se detacher, au lieu de le laisser flotter
            // sur des rues dont le contraste change a chaque carrefour.
            // Ajoute avant le bandeau, donc dessine derriere lui.
            addView(View(this@MainActivity).apply {
                background = ContextCompat.getDrawable(
                    this@MainActivity, R.drawable.bg_map_scrim_top
                )
            }, FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, dp(220f)
            ).apply { gravity = Gravity.TOP })
            // Bandeau de manoeuvre : pleine largeur en haut, facon Google
            // Maps, au lieu du carre de 140dp qui vivait dans le coin.
            addView(navigationWidget, FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                gravity = Gravity.TOP
                topMargin = dp(16f)
                leftMargin = dp(16f)
                rightMargin = dp(16f)
            })
            addView(bottomStack, FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                gravity = Gravity.BOTTOM
                leftMargin = dp(16f)
                rightMargin = dp(16f)
                bottomMargin = dp(16f)
            })
        }

        setContentView(frameLayout)

        // Encarts systeme. targetSdk 36 fait dessiner sous les barres
        // systeme sur Android 15+ : sans ca, le bandeau passerait sous
        // l'heure et la batterie, et la barre d'actions sous la barre de
        // navigation gestuelle. Sur les versions anterieures les encarts
        // recus valent 0 et les marges ci-dessus s'appliquent telles
        // quelles. Les marges ne sont reecrites que si elles changent
        // vraiment, pour ne pas relancer une passe de layout en boucle.
        ViewCompat.setOnApplyWindowInsetsListener(frameLayout) { _, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            val bannerParams = navigationWidget.layoutParams as FrameLayout.LayoutParams
            val stackParams = bottomStack.layoutParams as FrameLayout.LayoutParams
            val wantedTop = bars.top + dp(16f)
            val wantedBottom = bars.bottom + dp(16f)
            if (bannerParams.topMargin != wantedTop) {
                bannerParams.topMargin = wantedTop
                navigationWidget.requestLayout()
            }
            if (stackParams.bottomMargin != wantedBottom) {
                stackParams.bottomMargin = wantedBottom
                bottomStack.requestLayout()
            }
            insets
        }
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
    // Add delivery (formulaire puis placement par toucher sur la carte)
    // ----------------------------------------------------------------

    private fun showAddDeliveryDialog() {
        val padding = (16 * resources.displayMetrics.density).toInt()

        // Saisie a l'arret, mais dans une cabine : 18sp et de l'air entre
        // les champs, la ou les EditText nues par defaut donnaient quatre
        // lignes de 14sp collees. Le libelle du champ obligatoire le dit,
        // plutot que de laisser le chauffeur l'apprendre par le message
        // d'erreur apres avoir valide.
        fun field(hintText: String) = EditText(this).apply {
            hint = hintText
            textSize = 18f
            setPadding(0, dp(14f), 0, dp(14f))
        }
        val inputName    = field("Package name (required)")
        val inputClient  = field("Client")
        val inputAddress = field("Address")
        val inputPackage = field("Package note, e.g. fragile")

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
            .setPositiveButton("Choose position on map") { _, _ ->
                val name = inputName.text.toString().trim()
                if (name.isBlank()) {
                    Toast.makeText(this, "Package name is required", Toast.LENGTH_SHORT).show()
                    return@setPositiveButton
                }
                pendingDelivery = PendingDelivery(
                    name        = name,
                    clientName  = inputClient.text.toString().trim(),
                    address     = inputAddress.text.toString().trim(),
                    packageInfo = inputPackage.text.toString().trim()
                )
                Toast.makeText(this, "Tap the map to place the delivery", Toast.LENGTH_LONG).show()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun confirmDeliveryPlacement(pending: PendingDelivery, latLng: LatLng) {
        val position = "%.5f, %.5f".format(latLng.latitude, latLng.longitude)
        AlertDialog.Builder(this)
            .setTitle("Place the delivery here?")
            .setMessage("\"${pending.name}\"\nPosition: $position")
            .setPositiveButton("Add") { _, _ ->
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
                if (::wsClient.isInitialized && wsClient.isConnected) {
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
                Toast.makeText(this, "Delivery added to the plan", Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton("Reposition", null) // pendingDelivery conservé : re-toucher la carte
            .setNeutralButton("Cancel delivery") { _, _ ->
                pendingDelivery = null
                Toast.makeText(this, "Add cancelled", Toast.LENGTH_SHORT).show()
            }
            .show()
    }

    // ----------------------------------------------------------------
    // Callbacks WebSocket
    // ----------------------------------------------------------------

    private fun syncPlanningWithServer() {
        // wsClient est initialisé de façon asynchrone (découverte mDNS) ;
        // TripService peut notifier de nouveaux trajets (venant du serveur IA,
        // déjà connecté à ce stade) avant que ça soit prêt.
        if (!::wsClient.isInitialized || !wsClient.isConnected) return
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

    private fun handleRoute(response: RouteResponse) {
        val coordinates = response.geometry.coordinates
        val destinationName = response.destination_name
        val map = currentMap
        val style = currentStyle
        if (map != null && style != null) {
            currentRouteCoords = coordinates
            setNavigationActive(true)
            MapLibreService.drawRoute(map, style, coordinates)
            navigationWidget.visibility = View.VISIBLE

            // Affichage immédiat de l'ETA de route dès son calcul, plutôt
            // que d'attendre le premier navigation_update (qui arrive dans
            // le même lot de messages en temps normal, mais autant ne pas
            // en dépendre) -- total_distance_m/total_duration_s étaient
            // reçus et parsés depuis le début mais jamais utilisés ici.
            // Réutilisé aussi comme repère visuel "nouvelle route calculée"
            // avant que le premier virage réel ne soit connu.
            navigationWidget.update(
                type = 11, // départ (voir drawableForType)
                distanceM = response.total_distance_m,
                streetName = "",
                instruction = "Route calculated",
                exitNumber = null
            )
            // L'ETA n'est plus dessinee dans le bandeau (elle y tenait sur
            // une ligne de dp(10f)) : elle part dans le bloc ETA de la
            // barre du bas, en 24sp.
            showRouteRail(etaLine(response.total_duration_s), null)
            Log.d("MAIN", "Route tracée vers $destinationName")
        }

        // Nouvelle liste virage-par-virage -- remplace l'ancienne (index 0,
        // on vient de (re)partir). Si la feuille est déjà ouverte (rare
        // juste après un handleRoute, mais possible après un
        // resume/reconnect), la mettre à jour tout de suite plutôt que
        // d'attendre le prochain tap.
        lastRouteSteps = response.steps
        lastCurrentStepIndex = 0
        turnByTurnSheet?.let { if (it.isShowing()) it.updateSteps(lastRouteSteps, 0) }

        // Relaie vers le serveur IA (voir pipeline_service_ws.py côté AI
        // server, branches "route"/"route_recalculated") : pas d'annonce
        // vocale pour ce message, juste une remise à zéro de l'etat de
        // suivi de manoeuvre, pour que la premiere instruction de CETTE
        // route soit bien annoncee meme si son texte est identique a la
        // derniere instruction parlee avant ce (re)depart.
        WebSocketAudioService.sendJson(mapOf("type" to "route"))
    }

    private fun handleNavigationUpdate(response: NavigationUpdateResponse) {
        // Bandeau de manoeuvre : uniquement "combien de metres" et "quelle
        // rue", comme la bande haute de Google Maps. L'ETA a quitte cette
        // vue (voir NavigationWidget) pour la barre du bas.
        navigationWidget.update(
            type = getManeuverTypeInt(response.next_maneuver),
            distanceM = response.distance_to_maneuver_m,
            streetName = response.instruction,
            instruction = response.instruction,
            exitNumber = null
        )

        // Bloc ETA. Il n'apparait plus seulement quand il reste des arrets
        // APRES celui-ci : l'heure d'arrivee a la livraison en cours est
        // disponible a chaque tick (remaining_duration_s) et c'est, avec la
        // distance a la prochaine manoeuvre, ce que le chauffeur regarde le
        // plus. Elle etait jusqu'ici dessinee en dp(10f) dans le coin du
        // carre de manoeuvre, et disparaissait completement sur la derniere
        // livraison de la tournee.
        //
        // La deuxieme ligne (reste de la tournee) garde sa condition
        // d'origine : au moins un arret apres celui-ci ET un total calcule
        // par le serveur (tour_remaining_duration_s est null si le lookup
        // OSRM /table a echoue -- voir NavigationUpdateResponse).
        val tourLine = if (response.stops_remaining_after_current > 0 &&
            response.tour_remaining_duration_s != null
        ) {
            val stopsLabel = if (response.stops_remaining_after_current == 1)
                "1 stop after this one" else "${response.stops_remaining_after_current} stops after this one"
            "$stopsLabel · route ends ${formatClockArrival(response.tour_remaining_duration_s.toInt())}"
        } else {
            null
        }
        showRouteRail(etaLine(response.remaining_duration_s), tourLine)

        // Suit l'étape courante pour la feuille virage-par-virage (voir
        // showTurnByTurnSheet()) -- mémorisé même quand la feuille n'est
        // pas ouverte, pour qu'un tap ultérieur l'ouvre déjà au bon
        // endroit plutôt qu'à l'étape 0.
        //
        // handleNavigationUpdate() est appelée à CHAQUE tick GPS (voir la
        // note plus bas sur la cadence d'annonce vocale, gérée côté
        // serveur), donc current_step_index ne change que sur une vraie
        // nouvelle manoeuvre -- c'est précisément le signal que
        // AssistantAvatarView.pulseManeuver() attend (voir sa doc) pour ne
        // faire bouger l'orbe que sur un événement réel, jamais en continu.
        val maneuverChanged = response.current_step_index != lastCurrentStepIndex
        lastCurrentStepIndex = response.current_step_index
        turnByTurnSheet?.let { if (it.isShowing()) it.updateCurrentIndex(response.current_step_index) }
        if (maneuverChanged) assistantAvatar.pulseManeuver()

        // Relaie l'instruction virage-par-virage vers le serveur IA pour
        // qu'il la prononce a voix haute (voir handle_navigation_update
        // dans pipeline_service_ws.py -- la cadence d'annonce -- une fois
        // loin, un rappel une fois proche, jamais a chaque tick GPS -- est
        // geree entierement cote serveur IA, l'app se contente de relayer
        // chaque navigation_update tel quel).
        //
        // Relaie TOUS les champs de NavigationUpdateResponse, pas
        // seulement le sous-ensemble que le serveur IA lit aujourd'hui
        // (voir la trouvaille "schema drift" de la revue d'architecture
        // dans session_progress_notes.md) : cette map choisissait les
        // champs a la main sans aucun controle du compilateur la reliant
        // a la vraie forme du message, et avait donc silencieusement
        // manque 4 champs ajoutes plus tot dans ce meme projet --
        // tour_remaining_duration_s/tour_remaining_distance_m/
        // stops_remaining_after_current/current_step_index. Rien cote
        // serveur IA ne les lit encore (voir pipeline_service_ws.py), ce
        // qui est sans risque : payload.get(...) ignore simplement les
        // cles qu'il ne connait pas -- mais ils sont maintenant
        // disponibles pour un futur skill sans necessiter un changement
        // Android supplementaire. Les deux champs "tour_remaining_*" sont
        // nullables (null seulement si le calcul OSRM /table a echoue
        // cote serveur nav) -- convertis en JSONObject.NULL explicite
        // plutot que d'etre silencieusement absents, puisque le type
        // Map<String, Any> de sendJson() ne peut pas contenir un null
        // Kotlin directement.
        WebSocketAudioService.sendJson(
            mapOf(
                "type" to "navigation_update",
                "instruction" to response.instruction,
                "distance_to_maneuver_m" to response.distance_to_maneuver_m,
                "bearing" to response.bearing,
                "next_maneuver" to response.next_maneuver,
                "remaining_duration_s" to response.remaining_duration_s,
                "remaining_distance_m" to response.remaining_distance_m,
                "tour_remaining_duration_s" to (response.tour_remaining_duration_s ?: JSONObject.NULL),
                "tour_remaining_distance_m" to (response.tour_remaining_distance_m ?: JSONObject.NULL),
                "stops_remaining_after_current" to response.stops_remaining_after_current,
                "current_step_index" to response.current_step_index
            )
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
        actionBar.hideEta()
        setNavigationActive(false)
        currentDestination = null

        val trip = TripService.trips.getOrNull(response.destination_index)
        val tripId = trip?.id ?: "del_${System.currentTimeMillis()}"
        currentArrivalTripId = tripId

        // Annonce vocale de l'arrivee (voir handle_navigation_arrival dans
        // pipeline_service_ws.py) -- envoyee AVANT sendArrived() ci-dessous
        // pour que "You've arrived at X" se joue avant l'eventuelle
        // bascule vers le flux de confirmation photo (mode
        // delivery_confirmation), plutot qu'apres ou en meme temps.
        // A verifier en test live : si le prompt d'ouverture du flux photo
        // parle presque immediatement, il pourrait interrompre cette
        // annonce avant qu'elle ne finisse (barge-in cote serveur IA) --
        // pas encore observe, juste un risque theorique note ici.
        WebSocketAudioService.sendJson(
            mapOf(
                "type" to "arrival",
                "destination_name" to response.destination_name,
                "destination_index" to response.destination_index
            )
        )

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
        // Peut être déclenché par une commande vocale du serveur IA (déjà
        // connecté indépendamment) avant que wsClient (nav, découverte mDNS
        // asynchrone) soit prêt. On ne marque pas resolvedTripIds dans ce cas
        // pour permettre un nouvel essai une fois la connexion établie.
        if (!::wsClient.isInitialized || !wsClient.isConnected) {
            Toast.makeText(this, "Not connected to the navigation server — try again in a moment", Toast.LENGTH_LONG).show()
            return
        }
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
                val msg = if (success) "Delivery confirmed by the AI server"
                          else "Delivery rejected: ${reason ?: "unknown reason"}"
                Toast.makeText(this, msg, Toast.LENGTH_LONG).show()
            }
        }

        // Le serveur IA peut aussi proposer d'afficher la liste des livraisons.
        DeliveryActionService.onShowDeliveriesList = {
            runOnUiThread { startActivity(Intent(this, TripsListActivity::class.java)) }
        }

        // "Montre les directions turn-by-turn" — ouvre la même feuille que le
        // tap sur navigationWidget/tripSummaryBar (voir showTurnByTurnSheet()).
        // showTurnByTurnSheet() gère déjà le cas "pas encore d'itinéraire" par
        // un Toast, donc rien de plus à faire ici côté absence de route.
        DeliveryActionService.onShowTurnByTurn = {
            runOnUiThread {
                Log.d("MAIN", "🎙️ Commande vocale: SHOW_TURN_BY_TURN")
                showTurnByTurnSheet()
            }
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

        // "Montre la carte" / "Recentre" — recolle la caméra sur la position
        // GPS courante. Correctif (2026-09-18) : avant, ceci recentrait
        // seulement la carte en mémoire sans jamais la faire réapparaître à
        // l'écran, donc la commande semblait ne rien faire dès que la liste
        // des livraisons (TripsListActivity, un écran séparé) ou la feuille
        // turn-by-turn (affichée par-dessus MainActivity) couvrait la carte.
        // Ne touche jamais à l'écran photo de preuve de livraison (voir
        // isPhotoCaptureActive) pour ne jamais abandonner une photo en cours.
        DeliveryActionService.onRecenter = {
            runOnUiThread {
                Log.d("MAIN", "🎙️ Commande vocale: RECENTER")
                if (DeliveryActionService.isPhotoCaptureActive) {
                    Log.d("MAIN", "RECENTER ignoré : capture photo de livraison en cours")
                } else {
                    // Ferme la feuille turn-by-turn si elle est ouverte.
                    turnByTurnSheet?.let { if (it.isShowing()) it.dismiss() }
                    // Ramène MainActivity au premier plan si un autre écran
                    // (liste des livraisons, réordonnancement...) le
                    // recouvre. CLEAR_TOP+SINGLE_TOP réutilise l'instance
                    // déjà existante (même chemin que le bouton retour de
                    // ces écrans) au lieu d'en recréer une : aucune perte de
                    // l'itinéraire/suivi GPS en cours. Sans effet si
                    // MainActivity est déjà au premier plan.
                    startActivity(Intent(this, MainActivity::class.java).apply {
                        flags = Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
                    })
                    currentMap?.let { MapLibreService.resumeTracking(it) }
                }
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

            // Petit repère visuel transitoire "recalcul en cours" (même
            // total_distance_m/total_duration_s reçus et déjà parsés
            // depuis le début, mais jusqu'ici jamais affichés) -- le
            // prochain navigation_update (qui suit dans le même lot en
            // temps normal) remplace ceci par la vraie instruction dans la
            // foulée. Ne remplace PAS l'annonce vocale volontairement
            // absente ici (voir commentaire plus bas) -- juste un signal
            // visuel, pas sonore, pour ne pas répéter "recalcul..." à
            // chaque déviation comme le ferait une annonce parlée.
            navigationWidget.update(
                type = getManeuverTypeInt("straight"),
                distanceM = response.total_distance_m,
                streetName = "",
                instruction = "Recalculating route...",
                exitNumber = null
            )
            showRouteRail(etaLine(response.total_duration_s), null)
            Log.d("MAIN", "Recalcul d'itinéraire reçu : ${response.reason}")
        }

        // Même chose que dans handleRoute() : nouvelle route = nouvelle
        // liste d'étapes, l'ancienne ne décrit plus la route à venir.
        lastRouteSteps = response.steps
        lastCurrentStepIndex = 0
        turnByTurnSheet?.let { if (it.isShowing()) it.updateSteps(lastRouteSteps, 0) }

        // Pas d'annonce vocale ici, volontairement -- un chauffeur qui
        // devie souvent declencherait un "recalculating..." a repetition
        // (voir le commentaire equivalent dans pipeline_service_ws.py) --
        // seulement la remise a zero du suivi de manoeuvre cote serveur IA.
        WebSocketAudioService.sendJson(mapOf("type" to "route_recalculated"))
    }

    private fun handleTourComplete() {
        navigationWidget.visibility = View.GONE
        actionBar.hideEta()
        setNavigationActive(false)
        currentDestination = null
        currentRouteCoords = null
        currentMap?.let { MapLibreService.stopTracking(it) }

        // Annonce vocale de fin de tournee (voir
        // handle_navigation_tour_complete dans pipeline_service_ws.py).
        WebSocketAudioService.sendJson(mapOf("type" to "tour_complete"))

        AlertDialog.Builder(this)
            .setTitle("Plan complete")
            .setMessage("All deliveries in the plan have been processed.")
            .setCancelable(false)
            .setPositiveButton("OK", null)
            .show()
    }

    private fun handleNavigationStopped() {
        navigationWidget.visibility = View.GONE
        actionBar.hideEta()
        setNavigationActive(false)
        currentDestination = null
        currentRouteCoords = null
        currentMap?.let { MapLibreService.stopTracking(it) }
        Toast.makeText(this, "Navigation paused", Toast.LENGTH_SHORT).show()
    }

    /**
     * Point unique de bascule de l'etat de navigation : tient le drapeau et
     * l'action principale de la barre du bas synchronises. L'etat affiche
     * suit celui rapporte par le serveur (route tracee, arrivee, fin de
     * tournee, pause) plutot que d'etre devine au moment du tap -- sinon un
     * "Stop route" resterait affiche apres une fin de tournee.
     */
    private fun setNavigationActive(active: Boolean) {
        isNavigationActive = active
        if (::actionBar.isInitialized) actionBar.setNavigating(active)
    }

    /**
     * Affiche (ou met a jour) le bloc ETA de la barre d'actions.
     *
     * @param primary   heure d'arrivee a la livraison EN COURS -- la ligne
     *                  d'instrument, 24sp condense.
     * @param secondary reste de la tournee apres cet arret, ou null quand
     *                  c'est la derniere livraison ou que le serveur n'a pas
     *                  pu calculer le total.
     *
     * Comportement en mode ancre (conduite), explicite comme l'exige
     * DESIGN.md pour tout element anime : la montee joue UNE fois, 220 ms,
     * et uniquement quand le bloc passe de masque a visible -- c'est-a-dire
     * sur un changement d'etat reel provoque par le chauffeur (demarrage
     * d'itineraire). Les mises a jour de texte qui suivent, a chaque tick
     * GPS, ne rejouent rien : une animation relancee chaque seconde serait
     * exactement l'animation continue que la note NHTSA de DESIGN.md
     * interdit au volant.
     */
    private fun showRouteRail(primary: String, secondary: String?) {
        actionBar.setEta(primary, secondary)
        if (tripSummaryBar.visibility != View.VISIBLE) {
            tripSummaryBar.alpha = 0f
            tripSummaryBar.translationY = dp(24f).toFloat()
            tripSummaryBar.visibility = View.VISIBLE
            tripSummaryBar.animate()
                .alpha(1f)
                .translationY(0f)
                .setDuration(220L)
                .start()
        }
    }

    /**
     * Ligne d'ETA facon Google Maps : "12 min · arrival 10:42". Les deux
     * moities repondent a deux questions differentes que le chauffeur se
     * pose ("encore combien de temps ?" et "j'y suis a quelle heure ?"),
     * d'ou les deux plutot qu'un compte a rebours seul.
     */
    private fun etaLine(remainingSeconds: Double): String {
        val seconds = remainingSeconds.toInt()
        return "${formatEta(seconds)} · arrival ${formatClockArrival(seconds)}"
    }

    /** dp -> pixels entiers, pour les vues construites en code. */
    private fun dp(value: Float): Int = (value * resources.displayMetrics.density).toInt()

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

    /**
     * Heure d'horloge d'arrivée façon Google Maps ("10:42"), calculée à
     * partir de maintenant + un nombre de secondes restantes. Format 24h
     * (locale par défaut) plutôt que AM/PM -- cohérent avec le reste de
     * l'app, entièrement en français.
     */
    private fun formatClockArrival(secondsFromNow: Int): String {
        val cal = java.util.Calendar.getInstance()
        cal.add(java.util.Calendar.SECOND, secondsFromNow)
        val fmt = java.text.SimpleDateFormat("HH:mm", java.util.Locale.getDefault())
        return fmt.format(cal.time)
    }

    /**
     * Ouvre (ou réutilise) la feuille de liste complète virage-par-virage.
     * Voir TurnByTurnSheet pour le choix d'implémentation (BottomSheetDialog).
     * lastRouteSteps/lastCurrentStepIndex sont tenus à jour en continu par
     * handleRoute()/handleRouteRecalculated()/handleNavigationUpdate(), donc
     * la feuille s'ouvre toujours déjà à la bonne étape, même si c'est la
     * toute première fois qu'elle est affichée.
     */
    private fun showTurnByTurnSheet() {
        if (lastRouteSteps.isEmpty()) {
            Toast.makeText(this, "Route not available yet", Toast.LENGTH_SHORT).show()
            return
        }
        val sheet = turnByTurnSheet ?: TurnByTurnSheet(this).also { turnByTurnSheet = it }
        sheet.updateSteps(lastRouteSteps, lastCurrentStepIndex)
        sheet.show()
    }

    // ----------------------------------------------------------------
    // Navigation
    // ----------------------------------------------------------------

    private fun onStartNavigationClicked() {
        if (!::wsClient.isInitialized || !wsClient.isConnected) {
            Toast.makeText(this, "Not connected to the server", Toast.LENGTH_SHORT).show()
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
            Toast.makeText(this, "No delivery planned in the plan", Toast.LENGTH_SHORT).show()
            return
        }

        // Pousser et synchroniser le planning courant avec le serveur avant de démarrer
        syncPlanningWithServer()

        wsClient.send(StartNavigationMessage())
    }

    private fun onStopNavigationClicked() {
        if (!::wsClient.isInitialized || !wsClient.isConnected) {
            Toast.makeText(this, "Not connected to the server", Toast.LENGTH_SHORT).show()
            return
        }
        wsClient.send(StopNavigationMessage())
    }

    private fun showDeliveryResultDialog(tripId: String) {
        val trip = TripService.getById(tripId)
        val label = trip?.name?.ifBlank { tripId } ?: tripId
        val detail = buildString {
            append("Delivery \"$label\"")
            if (!trip?.clientName.isNullOrBlank()) append("\nClient: ${trip?.clientName}")
            append("\n\nWas the delivery successful?")
        }
        AlertDialog.Builder(this)
            .setTitle("Arrived at destination")
            .setMessage(detail)
            .setCancelable(false)
            .setPositiveButton("Succeeded") { _, _ ->
                resolveDelivery(tripId, success = true)
            }
            .setNegativeButton("Failed") { _, _ ->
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
            .map { "${it.name} — ${it.tripCount} delivery(ies)" }
            .toMutableList()
        labels.add("➕ New plan")

        AlertDialog.Builder(this)
            .setTitle("Plans")
            .setItems(labels.toTypedArray()) { _, which ->
                if (which == plannings.size) {
                    stopNavigationIfActive()
                    PlanningManager.createNewPlanning()
                    syncPlanningWithServer()
                    Toast.makeText(this, "New plan created", Toast.LENGTH_SHORT).show()
                } else {
                    showPlanningActionsDialog(plannings[which])
                }
            }
            .setNegativeButton("Close", null)
            .show()
    }

    private fun showPlanningActionsDialog(planning: com.example.osm_map.planning.PlanningMeta) {
        AlertDialog.Builder(this)
            .setTitle(planning.name)
            .setItems(arrayOf(
                "Load (statuses reset to \"planned\")",
                "Delete this plan"
            )) { _, action ->
                when (action) {
                    0 -> {
                        stopNavigationIfActive()
                        if (PlanningManager.loadPlanning(planning.id)) {
                            syncPlanningWithServer()
                            Toast.makeText(this, "Plan loaded — statuses reset to \"planned\"", Toast.LENGTH_LONG).show()
                        } else {
                            Toast.makeText(this, "Unable to load this plan", Toast.LENGTH_SHORT).show()
                        }
                    }
                    1 -> {
                        AlertDialog.Builder(this)
                            .setTitle("Delete this plan?")
                            .setMessage("\"${planning.name}\" (${planning.tripCount} delivery(ies)) will be permanently deleted.")
                            .setPositiveButton("Delete") { _, _ ->
                                if (PlanningManager.deletePlanning(planning.id)) {
                                    syncPlanningWithServer()
                                    Toast.makeText(this, "Plan deleted", Toast.LENGTH_SHORT).show()
                                } else {
                                    Toast.makeText(this, "Unable to delete", Toast.LENGTH_SHORT).show()
                                }
                            }
                            .setNegativeButton("Cancel", null)
                            .show()
                    }
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun stopNavigationIfActive() {
        if (!isNavigationActive) return
        wsClient.send(StopNavigationMessage())
        navigationWidget.visibility = View.GONE
        // Masque aussi l'ETA : ce chemin (chargement d'un autre planning,
        // nouveau planning) ne le faisait pas, et laissait donc une heure
        // d'arrivee perimee a l'ecran. Passait inapercu tant que l'ETA
        // etait une ligne de dp(10f) dans un coin ; c'est maintenant la
        // valeur la plus lisible de la barre du bas.
        actionBar.hideEta()
        setNavigationActive(false)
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
            // L'attribution et le logo MapLibre sont ancres en bas a gauche
            // par defaut -- exactement sous la barre d'actions flottante et
            // la colonne d'outils depuis que les commandes sont posees SUR
            // la carte. Remontes sous le bandeau de manoeuvre pour rester
            // visibles (l'attribution des tuiles n'est pas decorative).
            // Fait ici et pas dans MapLibreService, marque intouchable dans
            // CLAUDE.md : c'est de l'orchestration d'ecran.
            map.uiSettings.logoGravity = Gravity.TOP or Gravity.START
            map.uiSettings.setLogoMargins(dp(16f), dp(180f), 0, 0)
            map.uiSettings.attributionGravity = Gravity.TOP or Gravity.START
            map.uiSettings.setAttributionMargins(dp(84f), dp(180f), 0, 0)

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
        // wsClient peut ne pas encore exister si la découverte mDNS (async)
        // n'a pas fini quand l'utilisateur quitte l'écran très rapidement.
        if (::wsClient.isInitialized) wsClient.destroy()
        mapView.onDestroy()

        // Fin de session côté serveur IA (l'app se ferme réellement ici,
        // MainActivity n'a pas d'intent-filter donc pas de recréation externe).
        TripService.onTripsUpdated = null
        WebSocketAudioService.onStateChanged = null
        WebSocketAudioService.onSpeakingChanged = null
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
