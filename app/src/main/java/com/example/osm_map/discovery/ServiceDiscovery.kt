package com.example.osm_map.discovery

import android.content.Context
import android.net.wifi.WifiManager
import android.os.Handler
import android.os.Looper
import android.util.Log
import java.net.Inet4Address
import java.net.InetAddress
import java.net.NetworkInterface
import java.util.concurrent.Executors
import javax.jmdns.JmDNS
import javax.jmdns.ServiceEvent
import javax.jmdns.ServiceListener

/**
 * Découverte mDNS des serveurs locaux (agent IA + serveur de navigation),
 * pour ne plus dépendre d'une IP codée en dur (Constants.kt / WSConstants.kt).
 *
 * Les deux serveurs Python annoncent leur présence via zeroconf :
 *  - agent IA           : "_voiceagent._tcp.local."  (port 8001, TXT path="/ws")
 *  - serveur navigation : "_navbackend._tcp.local."   (port 8000, TXT path="/ws/navigation")
 *
 * Implémentation : JmDNS (bibliothèque Java pure), PAS android.net.nsd.NsdManager.
 * NsdManager délègue la découverte au service système Android (NsdService) et
 * s'est révélé peu fiable sur certains appareils (échec systématique,
 * "onStartDiscoveryFailed" code 0, y compris après plusieurs essais avec
 * délai — testé en conditions réelles sur Samsung SM-A145P). JmDNS gère ses
 * propres sockets multicast directement, sans dépendre de ce service système,
 * ce qui contourne le problème.
 *
 * Sécurité : si la découverte échoue ou prend trop de temps (mDNS bloqué,
 * serveur pas encore démarré...), on retombe automatiquement sur
 * [fallbackUrl] — l'app ne doit jamais rester bloquée à cause du mDNS.
 */
object ServiceDiscovery {
    private const val TAG = "ServiceDiscovery"

    // Pool partagé : JmDNS fait de l'I/O bloquant (création de socket
    // multicast, résolution, fermeture) → jamais sur le thread principal.
    private val executor = Executors.newCachedThreadPool()

    fun discoverWebSocketUrl(
        context: Context,
        serviceType: String,
        timeoutMs: Long,
        fallbackUrl: String,
        onResult: (String) -> Unit
    ) {
        val appContext = context.applicationContext
        val mainHandler = Handler(Looper.getMainLooper())

        // Sur beaucoup d'appareils, les paquets multicast (dont mDNS) sont
        // filtrés pour économiser la batterie tant qu'on n'a pas ce verrou.
        val wifiManager = appContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
        val multicastLock = try {
            wifiManager?.createMulticastLock("jmdns-lock-$serviceType")?.apply {
                setReferenceCounted(true)
                acquire()
            }
        } catch (e: Exception) {
            Log.w(TAG, "Impossible d'acquérir le multicast lock: ${e.message}")
            null
        }

        var finished = false
        var jmdns: JmDNS? = null

        fun finish(url: String) {
            if (finished) return
            finished = true
            mainHandler.removeCallbacksAndMessages(null)
            // On remonte le résultat tout de suite : la fermeture de JmDNS
            // (I/O bloquant) ne doit jamais retarder l'appelant.
            mainHandler.post { onResult(url) }
            executor.execute {
                try {
                    jmdns?.close()
                } catch (e: Exception) {
                    Log.d(TAG, "jmdns.close: ${e.message}")
                }
                try {
                    if (multicastLock?.isHeld == true) multicastLock.release()
                } catch (e: Exception) {
                    Log.d(TAG, "multicastLock.release: ${e.message}")
                }
            }
        }

        // Filet de sécurité global : si rien n'est résolu à temps, fallback.
        mainHandler.postDelayed({
            Log.w(TAG, "Timeout mDNS (${timeoutMs}ms) pour $serviceType, fallback: $fallbackUrl")
            finish(fallbackUrl)
        }, timeoutMs)

        executor.execute {
            try {
                val localAddress = getLocalIpv4Address(appContext)
                if (localAddress == null) {
                    Log.w(TAG, "Pas d'adresse IPv4 locale (WiFi non connecté ?), fallback: $fallbackUrl")
                    finish(fallbackUrl)
                    return@execute
                }
                Log.d(TAG, "JmDNS: création sur $localAddress pour $serviceType")
                val instance = JmDNS.create(localAddress, "android-${android.os.Build.MODEL}")
                jmdns = instance
                if (finished) {
                    // Timeout déjà déclenché pendant la création (rare mais possible)
                    try { instance.close() } catch (_: Exception) {}
                    return@execute
                }

                instance.addServiceListener(serviceType, object : ServiceListener {
                    override fun serviceAdded(event: ServiceEvent) {
                        if (finished) return
                        Log.d(TAG, "JmDNS: service trouvé ${event.name}, résolution...")
                        // Bloquant, mais on est déjà sur un thread de fond.
                        instance.requestServiceInfo(event.type, event.name, 3000)
                    }

                    override fun serviceRemoved(event: ServiceEvent) {
                        Log.d(TAG, "JmDNS: service perdu ${event.name}")
                    }

                    override fun serviceResolved(event: ServiceEvent) {
                        if (finished) return
                        val info = event.info
                        val host = info.inet4Addresses.firstOrNull()?.hostAddress
                        if (host == null) {
                            Log.w(TAG, "JmDNS: service résolu sans adresse IPv4, ignoré")
                            return
                        }
                        val port = info.port
                        val path = info.getPropertyString("path") ?: "/"
                        val url = "ws://$host:$port$path"
                        Log.i(TAG, "JmDNS: service résolu → $url")
                        finish(url)
                    }
                })
            } catch (e: Exception) {
                Log.e(TAG, "Erreur JmDNS (${e.javaClass.simpleName}): ${e.message}", e)
                finish(fallbackUrl)
            }
        }
    }

    /**
     * Adresse IPv4 locale de l'interface WiFi — nécessaire pour que JmDNS
     * écoute/émette sur la bonne interface (et non sur les données mobiles,
     * une interface VPN, etc.). Deux stratégies, la seconde en repli.
     */
    private fun getLocalIpv4Address(context: Context): InetAddress? {
        // 1) WifiManager : rapide, suffisant sur la grande majorité des appareils.
        try {
            val wifiManager = context.applicationContext
                .getSystemService(Context.WIFI_SERVICE) as? WifiManager
            val ipInt = wifiManager?.connectionInfo?.ipAddress ?: 0
            if (ipInt != 0) {
                val bytes = byteArrayOf(
                    (ipInt and 0xff).toByte(),
                    (ipInt shr 8 and 0xff).toByte(),
                    (ipInt shr 16 and 0xff).toByte(),
                    (ipInt shr 24 and 0xff).toByte()
                )
                val addr = InetAddress.getByAddress(bytes)
                if (!addr.isLoopbackAddress) return addr
            }
        } catch (e: Exception) {
            Log.d(TAG, "getLocalIpv4Address (WifiManager): ${e.message}")
        }

        // 2) Repli : parcourir les interfaces réseau actives.
        try {
            val interfaces = NetworkInterface.getNetworkInterfaces()
            for (iface in interfaces) {
                if (!iface.isUp || iface.isLoopback) continue
                for (addr in iface.inetAddresses) {
                    if (addr is Inet4Address && !addr.isLoopbackAddress) {
                        return addr
                    }
                }
            }
        } catch (e: Exception) {
            Log.d(TAG, "getLocalIpv4Address (NetworkInterface): ${e.message}")
        }
        return null
    }
}
