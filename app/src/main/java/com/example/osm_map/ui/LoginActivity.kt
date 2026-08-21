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
import com.example.osm_map.R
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

        // Masquer les champs hérités inutiles (layout conservé)
        findViewById<View>(R.id.inputLayout)?.visibility  = View.GONE
        findViewById<View>(R.id.btnValidate)?.visibility  = View.GONE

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
                when (state) {
                    WebSocketAudioService.State.CONNECTING ->
                        showStatus("Connexion en cours...", true)
                    WebSocketAudioService.State.CONNECTED -> {
                        showStatus("Connecté — démarrage du micro...", true)
                        // ✅ Démarrer le micro immédiatement (comme ws.onopen dans test.html)
                        // Le serveur écoute dès la connexion
                        if (hasAudioPermission()) startAudioCapture()
                    }
                    WebSocketAudioService.State.RECONNECTING ->
                        showStatus("Reconnexion...", true)
                    WebSocketAudioService.State.DISCONNECTED ->
                        showStatus("Connexion perdue. Reconnexion...", true)
                }
            }
        }

        // ✅ auth.status="waiting" : le micro est déjà actif (démarré sur CONNECTED)
        // On met juste à jour le statut visuel
        AuthService.onAuthWaiting = {
            runOnUiThread {
                showStatus("Authentification en cours — parlez maintenant", true)
            }
        }

        // ── Transcript live (feedback visuel pendant la parole) ───────
        AuthService.onAuthTranscript = { text ->
            runOnUiThread {
                showStatus("J'entends : « $text »", true)
            }
        }

        // ── Protocole auth.status = "ok" ─────────────────────────────
        AuthService.onAuthSuccess = {
            runOnUiThread {
                Log.d(TAG, "✅ Auth réussie → MainActivity")
                showStatus("Identification réussie !", false)
                Toast.makeText(this, "Livreur identifié ✓", Toast.LENGTH_SHORT).show()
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
                showStatus(message, true)
                // Le serveur peut relancer auth.status="waiting" automatiquement
                // si le mode le permet — pas besoin d'action côté client
            }
        }

        // Affichage initial
        if (WebSocketAudioService.isConnected) {
            showStatus("Connecté — en attente du serveur...", true)
        } else {
            showStatus("Connexion en cours...", true)
        }
    }

    // ----------------------------------------------------------------
    // Audio
    // ----------------------------------------------------------------

    @RequiresApi(Build.VERSION_CODES.O)
    private fun startWebSocket() {
        CallForegroundService.start(this, WSConstants.WebsocketURL)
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
                showStatus("Permission micro requise pour l'authentification", false)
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