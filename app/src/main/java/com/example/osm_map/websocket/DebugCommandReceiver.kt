package com.example.osm_map.websocket

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ApplicationInfo
import android.os.Build
import android.util.Log

/**
 * DEBUG-ONLY entry point (added 2026-09-17) so auth/voice commands can be
 * driven from a PC via adb when the developer can't speak into the phone,
 * e.g.:
 *   adb shell am broadcast -a com.example.osm_map.routemate.DEBUG_SEND_TEXT --es text "one two three four"
 *
 * Sends the exact same JSON messages test.html already sends for text-based
 * login/chat ({"type":"auth","serial":...} / {"type":"text","text":...}),
 * but from INSIDE the real app, through the real WebSocketAudioService /
 * AuthService singletons -- so the real app UI reacts exactly as it would
 * to spoken input, just without needing the microphone or Whisper.
 *
 * Only activates when the running build is actually debuggable, checked at
 * runtime via ApplicationInfo.FLAG_DEBUGGABLE (true for `gradlew
 * installDebug`, false for a release build) -- so this is inert even if
 * left in a release APK by mistake. No gradle/buildFeatures change needed
 * for this check.
 *
 * Note: reaching this receiver from `adb shell am broadcast` requires
 * RECEIVER_EXPORTED (adb sends as a different UID than the app, so
 * RECEIVER_NOT_EXPORTED would silently drop it). That means, while this is
 * registered, any other app on the phone could also send it plain text --
 * acceptable for a temporary debug build, not something to ship.
 *
 * This is temporary scaffolding, not meant to ship long-term. To remove it
 * entirely later: delete this file, and in CallForegroundService.kt delete
 * the "debugReceiver" field and the two lines marked
 * "// DEBUG ENTRY POINT" (one register call in onCreate, one unregister
 * call in onDestroy). Nothing else references this class.
 */
object DebugCommandReceiver {
    private const val TAG = "DebugCommandReceiver"
    private const val ACTION_SEND_TEXT = "com.example.osm_map.routemate.DEBUG_SEND_TEXT"
    private const val EXTRA_TEXT = "text"

    fun register(context: Context): BroadcastReceiver? {
        val isDebuggable =
            (context.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE) != 0
        if (!isDebuggable) return null

        val receiver = object : BroadcastReceiver() {
            override fun onReceive(ctx: Context?, intent: Intent?) {
                val text = intent?.getStringExtra(EXTRA_TEXT)?.trim()
                if (text.isNullOrEmpty()) return

                val authenticated = AuthService.state == AuthService.State.SUCCESS
                Log.i(TAG, "Injected text: '$text' (authenticated=$authenticated)")

                if (!authenticated) {
                    WebSocketAudioService.sendJson(mapOf("type" to "auth", "serial" to text))
                } else {
                    WebSocketAudioService.sendJson(mapOf("type" to "text", "text" to text))
                }
            }
        }

        val filter = IntentFilter(ACTION_SEND_TEXT)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            context.registerReceiver(receiver, filter, Context.RECEIVER_EXPORTED)
        } else {
            @Suppress("UnspecifiedRegisterReceiverFlag")
            context.registerReceiver(receiver, filter)
        }

        Log.i(TAG, "Registered -- trigger with: adb shell am broadcast -a $ACTION_SEND_TEXT --es text \"...\"")
        return receiver
    }

    fun unregister(context: Context, receiver: BroadcastReceiver?) {
        if (receiver == null) return
        try {
            context.unregisterReceiver(receiver)
        } catch (e: IllegalArgumentException) {
            // Already unregistered -- fine.
        }
    }
}
