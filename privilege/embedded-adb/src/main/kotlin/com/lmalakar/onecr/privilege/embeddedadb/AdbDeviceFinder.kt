package com.lmalakar.onecr.privilege.embeddedadb

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock

/**
 * Finds this phone's own adbd services via mDNS — the same discovery adb itself
 * uses (adb_mdns.h):
 *   _adb-tls-pairing._tcp  — advertised while the "Pair device with pairing code"
 *                            dialog is open (port: pairing service)
 *   _adb-tls-connect._tcp  — the main wireless-debugging adbd port
 *
 * NSD needs no runtime permission and works on the local network segment.
 */
class AdbDeviceFinder(private val context: Context) {

    /** A discovered adb service instance. */
    data class FoundService(
        val name: String,
        val host: String,
        val port: Int,
        val kind: Kind,
    )

    enum class Kind { PAIRING, CONNECT }

    /**
     * Blocking discovery for [timeoutMs]. Returns every adb TLS service seen in
     * that window (usually exactly this device; a second debugged device may add
     * another instance).
     */
    fun discover(kind: Kind, timeoutMs: Long = 4000): List<FoundService> {
        val nsd = context.getSystemService(Context.NSD_SERVICE) as? NsdManager ?: return emptyList()
        val found = LinkedHashSet<FoundService>()
        val foundLock = ReentrantLock()
        val done = CountDownLatch(1)
        // NsdManager on API 30–32 resolves ONE service at a time — concurrent
        // resolveService calls fail silently ("already in progress"). Serialize:
        // resolve the first service, and pick up the next when it completes.
        val pending = ArrayDeque<NsdServiceInfo>()
        val resolveGate = ReentrantLock()
        var resolving = false

        fun resolveNext(nsd: NsdManager) {
            val next = resolveGate.withLock {
                if (resolving) return
                pending.removeFirstOrNull()
            } ?: return
            resolveGate.withLock { resolving = true }
            runCatching {
                nsd.resolveService(
                    next,
                    object : NsdManager.ResolveListener {
                        override fun onResolveFailed(info: NsdServiceInfo, errorCode: Int) = finishResolve(nsd)
                        override fun onServiceResolved(info: NsdServiceInfo) {
                            val host = info.host?.hostAddress
                            val port = info.port
                            if (!host.isNullOrEmpty() && port > 0) {
                                foundLock.withLock {
                                    found.add(
                                        FoundService(info.serviceName ?: "", host, port, kind),
                                    )
                                }
                            }
                            finishResolve(nsd)
                        }

                        private fun finishResolve(nsd: NsdManager) {
                            resolveGate.withLock { resolving = false }
                            resolveNext(nsd)
                        }
                    },
                )
            }.onFailure {
                resolveGate.withLock { resolving = false }
                resolveNext(nsd)
            }
        }

        val discoveryListener = object : NsdManager.DiscoveryListener {
            override fun onDiscoveryStarted(serviceType: String) = Unit
            override fun onStartDiscoveryFailed(serviceType: String, errorCode: Int) {
                done.countDown()
            }

            override fun onServiceFound(serviceInfo: NsdServiceInfo) {
                resolveGate.withLock { pending.addLast(serviceInfo) }
                resolveNext(nsd)
            }

            override fun onServiceLost(serviceInfo: NsdServiceInfo) = Unit
            override fun onDiscoveryStopped(serviceType: String) = Unit
            override fun onStopDiscoveryFailed(serviceType: String, errorCode: Int) = Unit
        }

        val type = when (kind) {
            Kind.PAIRING -> SERVICE_TYPE_PAIRING
            Kind.CONNECT -> SERVICE_TYPE_CONNECT
            else -> SERVICE_TYPE_CONNECT
        }
        val started = runCatching { nsd.discoverServices(type, NsdManager.PROTOCOL_DNS_SD, discoveryListener) }
        if (started.isFailure) return emptyList()

        done.await(timeoutMs, TimeUnit.MILLISECONDS)
        runCatching { nsd.stopServiceDiscovery(discoveryListener) }
        return foundLock.withLock { found.toList() }
    }

    companion object {
        // DNS-SD service types need the leading underscore (RFC 6335); adb
        // advertises these exact strings (adb_mdns.h ADB_FULL_MDNS_SERVICE_TYPE).
        // The old underscore-less types matched nothing, so discovery always
        // came back empty (fixed v0.3.9).
        const val SERVICE_TYPE_PAIRING = "_adb-tls-pairing._tcp."
        const val SERVICE_TYPE_CONNECT = "_adb-tls-connect._tcp."
    }
}
