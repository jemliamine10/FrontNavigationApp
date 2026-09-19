package com.example.osm_map.ui

import android.Manifest
import android.annotation.SuppressLint
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.util.Log
import android.view.View
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.annotation.RequiresApi
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import android.view.animation.OvershootInterpolator
import com.example.osm_map.R
import com.example.osm_map.discovery.ServiceDiscovery
import com.example.osm_map.websocket.AuthService
import com.example.osm_map.websocket.CallForegroundService
import com.example.osm_map.websocket.WSConstants
import com.example.osm_map.websocket.WebSocketAudioService

/**
 * Écran d'authentification vocale.
 *
 * Flux (protocole .md) :
 *  1. WS s'ouvre → serveur envoie welcome
 *  2. Serveur envoie auth.status="waiting" → micro démarre, UI : "Parlez maintenant"
 *  3a. auth.status="ok"     → MainActivity
 *  3b. auth.status="failed" → afficher erreur, attendre retry du serveur
 */
class LoginActivity : AppCompatActivity() {

    private lateinit var txtStatus:       TextView
    private lateinit var statusContainer: View
    private lateinit var progressBar:     ProgressBar
    private lateinit var assistantAvatar: AssistantAvatarView
    private lateinit var greetingBubble:  View
    private lateinit var txtHeadline:     TextView
    private lateinit var txtSubStatus:    TextView
    private lateinit var voiceWaveform:   VoiceWaveformView

    /** true une fois qu'on est passé en mode "gros statut" (écoute ou
     *  identification) — voir showHeadline(). Tant que c'est false, les
     *  messages de statut vont vers l'ancienne petite légende (statusContainer),
     *  comme avant le passage en mode écoute (connexion, reconnexion, erreurs
     *  réseau). */
    private var listeningModeActive = false

    private val backCallback = object : OnBackPressedCallback(true) {
        override fun handleOnBackPressed() { finishAffinity() }
    }

    @RequiresApi(Build.VERSION_CODES.O)
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_login)

        txtStatus        = findViewById(R.id.txtStatus)
        statusContainer  = findViewById(R.id.statusContainer)
        progressBar      = findViewById(R.id.progressBar)
        assistantAvatar  = findViewById(R.id.assistantAvatar)
        greetingBubble   = findViewById(R.id.greetingBubble)
        txtHeadline      = findViewById(R.id.txtHeadline)
        txtSubStatus     = findViewById(R.id.txtSubStatus)
        voiceWaveform    = findViewById(R.id.voiceWaveform)
        assistantAvatar.setConnected(WebSocketAudioService.isConnected)

        // Le formulaire de saisie manuelle hérité est masqué directement dans
        // le layout (jamais câblé à un vrai traitement de soumission — voir
        // le commentaire dans activity_login.xml), donc plus rien à cacher ici.

        // ── Accueil animé ─────────────────────────────────────────────
        // L'orbe "arrive" (pop) et la bulle de bienvenue apparaît juste
        // après, indépendamment de l'état de la connexion WS (qui peut
        // prendre une seconde ou deux) -- le driver voit l'app lui dire
        // bonjour dès l'ouverture de l'écran, pas seulement une fois
        // connectée au serveur.
        assistantAvatar.playPopIn()
        greetingBubble.postDelayed({
            greetingBubble.animate()
                .alpha(1f)
                .scaleX(1f)
                .scaleY(1f)
                .setDuration(320)
                .setInterpolator(OvershootInterpolator(1.6f))
                .start()
        }, 260L)

        onBackPressedDispatcher.addCallback(this, backCallback)

        // MapLibre gère le GPS directement via son LocationComponent (FusedLocationProvider)
        // → pas besoin de GpsManager ici

        // ── Démarrer la connexion WebSocket ──────────────────────────
        if (hasAudioPermission()) {
            startWebSocket()
        } else {
            ActivityCompat.requestPermissions(
                this,
                arrayOf(Manifest.permission.RECORD_AUDIO),
                AUDIO_PERMISSION_REQUEST
            )
        }

        // ── Réagir aux changements d'état WS ─────────────────────────
        WebSocketAudioService.onStateChanged = { state ->
            runOnUiThread {
                assistantAvatar.setConnected(state == WebSocketAudioService.State.CONNECTED)
                when (state) {
                    WebSocketAudioService.State.CONNECTING ->
                        showStatus("Connecting...", true)
                    WebSocketAudioService.State.CONNECTED -> enterListeningState()
                    WebSocketAudioService.State.RECONNECTING -> {
                        listeningModeActive = false
                        hideHeadline()
                        showStatus("Reconnecting...", true)
                    }
                    WebSocketAudioService.State.DISCONNECTED -> {
                        listeningModeActive = false
                        hideHeadline()
                        showStatus("Connection lost. Reconnecting...", true)
                    }
                }
            }
        }

        // Avatar : anime la "bouche" pendant que l'assistant parle vraiment
        // (tts_start/tts_end/barge-in, voir WebSocketAudioService) -- ce
        // signal existait déjà mais n'était branché sur aucune vue avant.
        WebSocketAudioService.onSpeakingChanged = { speaking ->
            runOnUiThread {
                assistantAvatar.setSpeaking(speaking)
                // L'écoute reprend visuellement une fois que l'assistant a
                // fini de parler, tant que la connexion tient toujours --
                // le micro, lui, n'a jamais cessé d'écouter (voir plus haut).
                if (!speaking && WebSocketAudioService.isConnected) {
                    assistantAvatar.setListening(true)
                }
            }
        }

        // ✅ auth.status="waiting" : le micro est déjà actif (démarré sur CONNECTED,
        // ou par enterListeningState() ci-dessous si on l'a manqué -- voir
        // ensureListeningMode()). On met juste à jour le statut visuel.
        AuthService.onAuthWaiting = {
            runOnUiThread {
                ensureListeningMode()
                txtSubStatus.text = "Speak clearly — we're listening"
            }
        }

        // ── Transcript live (feedback visuel pendant la parole) ───────
        AuthService.onAuthTranscript = { text ->
            runOnUiThread {
                ensureListeningMode()
                txtSubStatus.text = "I hear: « $text »"
            }
        }

        // ── Protocole auth.status = "ok" ─────────────────────────────
        AuthService.onAuthSuccess = {
            runOnUiThread {
                Log.d(TAG, "✅ Auth réussie → MainActivity")
                showHeadline(
                    title = "Identification successful!",
                    subtitle = "Driver recognized — preparing your route...",
                    listening = false
                )
                Toast.makeText(this, "Driver identified ✓", Toast.LENGTH_SHORT).show()
                val intent = android.content.Intent(
                    this,
                    com.example.osm_map.MainActivity::class.java
                ).apply {
                    putExtra("AUTH_SUCCESS", true)
                    flags = android.content.Intent.FLAG_ACTIVITY_NEW_TASK or
                            android.content.Intent.FLAG_ACTIVITY_CLEAR_TASK
                }
                startActivity(intent)
                finish()
            }
        }

        // ── Protocole auth.status = "failed" / "error" ───────────────
        AuthService.onAuthFailed = { message ->
            runOnUiThread {
                Log.w(TAG, "❌ Auth échouée: $message")
                // Le micro continue d'écouter (le serveur relance souvent
                // auth.status="waiting" derrière) -- on garde donc les
                // barres d'écoute actives, seul le sous-texte reflète
                // l'erreur le temps que le serveur retente. ensureListeningMode()
                // couvre aussi le cas où on n'avait jamais basculé en mode
                // écoute pour cette instance (voir sa note plus bas) : sans
                // elle, un échec d'auth pouvait s'afficher sur l'ancienne
                // bulle de bienvenue, encore visible, au lieu du grand statut.
                ensureListeningMode()
                txtSubStatus.text = message
                // Le serveur peut relancer auth.status="waiting" automatiquement
                // si le mode le permet — pas besoin d'action côté client
            }
        }

        // Affichage initial. Cas important : si le WebSocket était DÉJÀ
        // connecté avant que cette instance de LoginActivity n'attache ses
        // callbacks (ex. Activity recréée pendant qu'une connexion précédente
        // était encore vivante dans le singleton WebSocketAudioService),
        // onStateChanged(CONNECTED) ne se redéclenche jamais pour cette
        // instance -- sans ce cas explicite, l'écran restait bloqué sur la
        // bulle de bienvenue indéfiniment, micro potentiellement jamais
        // relancé côté UI. Bug rapporté : "parfois le deuxième écran
        // n'apparaît pas quand l'agent dit de s'identifier".
        if (WebSocketAudioService.isConnected) {
            enterListeningState()
        } else {
            showStatus("Connecting...", true)
        }
    }

    // ----------------------------------------------------------------
    // Audio
    // ----------------------------------------------------------------

    @RequiresApi(Build.VERSION_CODES.O)
    private fun startWebSocket() {
        // Découverte mDNS du serveur IA sur le WiFi local — évite de dépendre
        // d'une IP codée en dur. Si la découverte échoue/expire (4s), on
        // retombe sur WSConstants.WebsocketURL sans bloquer l'utilisateur.
        ServiceDiscovery.discoverWebSocketUrl(
            context = this,
            serviceType = "_voiceagent._tcp.local.",
            timeoutMs = 7000L,
            fallbackUrl = WSConstants.WebsocketURL
        ) { url ->
            Log.i(TAG, "Serveur IA : $url")
            CallForegroundService.start(this, url)
        }
    }

    @SuppressLint("MissingPermission")
    private fun startAudioCapture() {
        WebSocketAudioService.startCall()
    }

    // ----------------------------------------------------------------
    // UI helpers
    // ----------------------------------------------------------------

    private fun showStatus(message: String, showProgress: Boolean) {
        runOnUiThread {
            statusContainer.visibility = View.VISIBLE
            txtStatus.text             = message
            progressBar.visibility     = if (showProgress) View.VISIBLE else View.GONE
        }
    }

    /**
     * Tout ce que déclenche une connexion active côté écran : démarre le
     * micro (idempotent — WebSocketAudioService.startCall() ignore l'appel
     * si déjà actif), anime les anneaux d'écoute, efface la bulle de
     * bienvenue et bascule sur le grand statut "Say your serial number".
     * Appelée depuis deux endroits : la transition CONNECTED normale, et
     * l'affichage initial de onCreate si le WebSocket était déjà connecté
     * à ce moment-là (voir la note plus haut sur la transition manquée).
     */
    private fun enterListeningState() {
        if (hasAudioPermission()) startAudioCapture()
        // Le micro tourne en continu (pas de bouton "push-to-talk") -- les
        // anneaux d'écoute reflètent donc directement cet état, coupés
        // uniquement pendant que l'assistant parle (voir onSpeakingChanged
        // et AssistantAvatarView.setSpeaking()).
        assistantAvatar.setListening(true)
        // Transition "Arrivée" → "Écoute" (voir le concept) : la bulle de
        // bienvenue s'efface, remplacée par le gros statut + l'indicateur
        // d'écoute réel.
        hideGreeting()
        showHeadline(
            title = "Say your serial number",
            subtitle = "Speak clearly — we're listening",
            listening = true
        )
    }

    /**
     * Filet de sécurité pour tout message d'authentification réel
     * (waiting/transcript/failed) : un tel message ne peut arriver QUE si
     * le WebSocket est bien connecté et le serveur écoute, donc s'il arrive
     * alors qu'on n'a jamais basculé en mode écoute pour cette instance
     * d'Activity, c'est que la transition CONNECTED a été manquée -- plutôt
     * que de dépendre uniquement d'avoir capté ce bon événement (fragile :
     * voir le bug "le deuxième écran n'apparaît parfois pas", causé par une
     * Activity recréée pendant qu'une connexion précédente restait vivante
     * dans le singleton WebSocketAudioService), on corrige l'état ici, sur
     * la simple preuve qu'un vrai message serveur vient d'arriver.
     */
    private fun ensureListeningMode() {
        if (!listeningModeActive) enterListeningState()
    }

    /** Efface la bulle de bienvenue (fondu), une fois — sans effet si elle
     *  est déjà invisible (rappelée à chaque reconnexion réussie). */
    private fun hideGreeting() {
        if (greetingBubble.alpha == 0f) return
        greetingBubble.animate()
            .alpha(0f)
            .scaleX(0.85f)
            .scaleY(0.85f)
            .setDuration(220)
            .start()
    }

    /**
     * Passe l'écran en mode "gros statut" (voir txtHeadline/txtSubStatus/
     * voiceWaveform dans activity_login.xml) : utilisé pour l'état d'écoute
     * active et pour la confirmation d'identification. Remplace la petite
     * légende (statusContainer) tant qu'il est actif — voir listeningModeActive.
     */
    private fun showHeadline(title: String, subtitle: String, listening: Boolean) {
        listeningModeActive = true
        statusContainer.visibility = View.GONE
        txtHeadline.text = title
        txtHeadline.visibility = View.VISIBLE
        txtSubStatus.text = subtitle
        txtSubStatus.visibility = View.VISIBLE
        if (listening) {
            voiceWaveform.visibility = View.VISIBLE
            voiceWaveform.start()
        } else {
            voiceWaveform.stop()
            voiceWaveform.visibility = View.GONE
        }
    }

    /** Revient à l'ancienne petite légende (connexion/reconnexion/erreur
     *  réseau) — voir les branches RECONNECTING/DISCONNECTED ci-dessus. */
    private fun hideHeadline() {
        txtHeadline.visibility = View.GONE
        txtSubStatus.visibility = View.GONE
        voiceWaveform.stop()
        voiceWaveform.visibility = View.GONE
    }

    // ----------------------------------------------------------------
    // Lifecycle
    // ----------------------------------------------------------------

    override fun onDestroy() {
        super.onDestroy()
        // Détacher les callbacks pour éviter les fuites mémoire
        AuthService.onAuthWaiting    = null
        AuthService.onAuthSuccess    = null
        AuthService.onAuthFailed     = null
        AuthService.onAuthTranscript = null
        WebSocketAudioService.onStateChanged = null
        WebSocketAudioService.onSpeakingChanged = null
    }

    // ----------------------------------------------------------------
    // Permissions
    // ----------------------------------------------------------------

    @RequiresApi(Build.VERSION_CODES.O)
    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<out String>,
        grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == AUDIO_PERMISSION_REQUEST) {
            if (grantResults.firstOrNull() == PackageManager.PERMISSION_GRANTED) {
                startWebSocket()
            } else {
                showStatus("Microphone permission required for authentication", false)
            }
        }
    }

    private fun hasAudioPermission() =
        ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) ==
                PackageManager.PERMISSION_GRANTED

    companion object {
        private const val TAG = "LoginActivity"
        private const val AUDIO_PERMISSION_REQUEST = 1002
    }
}