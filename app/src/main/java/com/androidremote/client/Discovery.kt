package com.androidremote.client

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.os.Handler
import android.os.Looper
import android.util.Log
import com.androidremote.net.Protocol
import java.net.Inet4Address

data class FoundDevice(val name: String, val host: String, val port: Int)

/** Finds hosts that are sharing on the local network (mDNS / DNS-SD). Callbacks on the main thread. */
class Discovery(context: Context, private val onChanged: (List<FoundDevice>) -> Unit) {
    private val nsd = context.getSystemService(NsdManager::class.java)
    private val main = Handler(Looper.getMainLooper())
    private val found = LinkedHashMap<String, FoundDevice>()
    private val resolveQueue = ArrayDeque<NsdServiceInfo>()
    private var resolving = false
    private var listener: NsdManager.DiscoveryListener? = null

    fun start() {
        if (listener != null) return
        val l = object : NsdManager.DiscoveryListener {
            override fun onDiscoveryStarted(serviceType: String) {}
            override fun onDiscoveryStopped(serviceType: String) {}
            override fun onStartDiscoveryFailed(serviceType: String, errorCode: Int) {
                Log.w(TAG, "Discovery failed: $errorCode")
            }
            override fun onStopDiscoveryFailed(serviceType: String, errorCode: Int) {}
            override fun onServiceFound(info: NsdServiceInfo) = main.post {
                resolveQueue.addLast(info)
                resolveNext()
            }.let {}
            override fun onServiceLost(info: NsdServiceInfo) = main.post {
                found.remove(info.serviceName)
                onChanged(found.values.toList())
            }.let {}
        }
        listener = l
        try {
            nsd.discoverServices(Protocol.NSD_SERVICE_TYPE, NsdManager.PROTOCOL_DNS_SD, l)
        } catch (e: Exception) {
            Log.w(TAG, "Discovery unavailable", e)
            listener = null
        }
    }

    fun stop() {
        listener?.let { try { nsd.stopServiceDiscovery(it) } catch (_: Exception) {} }
        listener = null
        resolveQueue.clear()
        found.clear()
    }

    @Suppress("DEPRECATION")
    private fun resolveNext() {
        if (resolving || listener == null) return
        val info = resolveQueue.removeFirstOrNull() ?: return
        resolving = true
        nsd.resolveService(info, object : NsdManager.ResolveListener {
            override fun onResolveFailed(serviceInfo: NsdServiceInfo, errorCode: Int) = main.post {
                resolving = false
                resolveNext()
            }.let {}

            override fun onServiceResolved(serviceInfo: NsdServiceInfo) = main.post {
                resolving = false
                val addr = serviceInfo.host
                if (addr != null && listener != null) {
                    val host = if (addr is Inet4Address) addr.hostAddress else addr.hostAddress?.substringBefore('%')
                    if (host != null) {
                        found[serviceInfo.serviceName] = FoundDevice(serviceInfo.serviceName, host, serviceInfo.port)
                        onChanged(found.values.toList())
                    }
                }
                resolveNext()
            }.let {}
        })
    }

    companion object {
        private const val TAG = "Discovery"
    }
}
