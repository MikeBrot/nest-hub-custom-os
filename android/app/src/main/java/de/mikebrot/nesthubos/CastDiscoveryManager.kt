package de.mikebrot.nesthubos

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.net.wifi.WifiManager
import java.util.concurrent.ConcurrentHashMap

data class DiscoveredCastDevice(
    val friendlyName: String,
    val modelName: String,
    val host: String,
    val port: Int,
    val deviceId: String,
) {
    val isNestHub: Boolean
        get() {
            val combined = "$modelName $friendlyName".lowercase()
            return combined.contains("nest hub") || combined.contains("home hub") || combined.contains("elaine")
        }

    override fun toString(): String {
        val tag = if (isNestHub) "[Nest Hub] " else ""
        return "$tag$friendlyName ($modelName) — $host:$port"
    }
}

/**
 * Discovers Google Nest Hub / Cast devices on the local Wi-Fi via Android NsdManager (_googlecast._tcp.).
 */
class CastDiscoveryManager(
    context: Context,
    private val logger: DebugLogStore,
) {

    private val appContext = context.applicationContext
    private val nsdManager = appContext.getSystemService(Context.NSD_SERVICE) as NsdManager
    private val wifiManager = appContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
    private val devices = ConcurrentHashMap<String, DiscoveredCastDevice>()

    private var discoveryListener: NsdManager.DiscoveryListener? = null
    private var multicastLock: WifiManager.MulticastLock? = null
    private val resolveQueue = java.util.concurrent.ConcurrentLinkedQueue<NsdServiceInfo>()
    private val resolveInFlight = java.util.concurrent.atomic.AtomicBoolean(false)
    @Volatile private var activeCallback: ((List<DiscoveredCastDevice>) -> Unit)? = null

    fun startDiscovery(onDevicesChanged: (List<DiscoveredCastDevice>) -> Unit) {
        stopDiscovery()
        devices.clear()
        resolveQueue.clear()
        resolveInFlight.set(false)
        activeCallback = onDevicesChanged

        try {
            multicastLock = wifiManager?.createMulticastLock("nesthub-mdns-lock")?.apply {
                setReferenceCounted(false)
                acquire()
            }
        } catch (e: Exception) {
            logger.log("MulticastLock Hinweis: ${e.message}", "WARN", "NSD")
        }

        logger.log("Starte mDNS/NSD-Suche nach _googlecast._tcp. ...", "INFO", "NSD")

        val listener = object : NsdManager.DiscoveryListener {
            override fun onDiscoveryStarted(regType: String) {
                logger.log("mDNS-Suche aktiv ($regType).", "INFO", "NSD")
            }

            override fun onServiceFound(serviceInfo: NsdServiceInfo) {
                if (!serviceInfo.serviceType.contains("_googlecast")) return
                resolveQueue.offer(serviceInfo)
                drainResolveQueue()
            }

            override fun onServiceLost(serviceInfo: NsdServiceInfo) {
                logger.log("Cast-Dienst getrennt: ${serviceInfo.serviceName}", "INFO", "NSD")
            }

            override fun onDiscoveryStopped(serviceType: String) {
                logger.log("mDNS-Suche beendet.", "INFO", "NSD")
            }

            override fun onStartDiscoveryFailed(serviceType: String, errorCode: Int) {
                logger.log("mDNS-Start fehlgeschlagen (Code=$errorCode).", "ERROR", "NSD")
                stopDiscovery()
            }

            override fun onStopDiscoveryFailed(serviceType: String, errorCode: Int) {
                logger.log("mDNS-Stopp fehlgeschlagen (Code=$errorCode).", "WARN", "NSD")
            }
        }

        discoveryListener = listener
        nsdManager.discoverServices("_googlecast._tcp.", NsdManager.PROTOCOL_DNS_SD, listener)
    }

    private fun drainResolveQueue() {
        if (!resolveInFlight.compareAndSet(false, true)) return
        val next = resolveQueue.poll()
        if (next == null) {
            resolveInFlight.set(false)
            return
        }
        @Suppress("DEPRECATION")
        nsdManager.resolveService(
            next,
            object : NsdManager.ResolveListener {
                override fun onResolveFailed(info: NsdServiceInfo, errorCode: Int) {
                    logger.log("Resolve fehlgeschlagen (${info.serviceName}, Code=$errorCode).", "WARN", "NSD")
                    resolveInFlight.set(false)
                    drainResolveQueue()
                }

                override fun onServiceResolved(resolved: NsdServiceInfo) {
                    try {
                        @Suppress("DEPRECATION")
                        val hostAddr = resolved.host?.hostAddress
                        if (hostAddr != null) {
                            val attrs = resolved.attributes
                            val fn = attrs["fn"]?.toString(Charsets.UTF_8) ?: resolved.serviceName
                            val md = attrs["md"]?.toString(Charsets.UTF_8) ?: "Google Cast"
                            val id = attrs["id"]?.toString(Charsets.UTF_8) ?: hostAddr

                            val device = DiscoveredCastDevice(
                                friendlyName = fn,
                                modelName = md,
                                host = hostAddr,
                                port = resolved.port.takeIf { it > 0 } ?: 8009,
                                deviceId = id,
                            )
                            devices["$hostAddr:${device.port}"] = device
                            logger.log("Cast-Gerät gefunden: $device", "INFO", "NSD")
                            activeCallback?.invoke(devices.values.sortedByDescending { it.isNestHub })
                        }
                    } finally {
                        resolveInFlight.set(false)
                        drainResolveQueue()
                    }
                }
            },
        )
    }

    fun stopDiscovery() {
        activeCallback = null
        resolveQueue.clear()
        resolveInFlight.set(false)
        discoveryListener?.let {
            try {
                nsdManager.stopServiceDiscovery(it)
            } catch (_: Exception) {
            }
        }
        discoveryListener = null
        multicastLock?.let {
            try {
                if (it.isHeld) it.release()
            } catch (_: Exception) {
            }
        }
        multicastLock = null
    }
}
