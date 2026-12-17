/*
 * Copyright (c) 2026 Chagai Friedlander
 *
 * SPDX-License-Identifier: AGPL-3.0-only
 */

package io.element.android.features.rageshake.impl.chagai

import android.content.Context
import android.net.ConnectivityManager
import android.net.DnsResolver
import android.net.LinkProperties
import android.net.Network
import android.net.NetworkCapabilities
import android.os.Build
import android.os.CancellationSignal
import android.provider.Settings
import okhttp3.Dns
import org.json.JSONArray
import org.json.JSONObject
import timber.log.Timber
import java.net.Inet4Address
import java.net.Inet6Address
import java.net.InetAddress
import java.net.UnknownHostException
import java.time.Instant
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

/**
 * Fork (Matrix Chat, chagai.42): **network diagnostics** for "Offline / Server unreachable".
 *
 * Written for a phone (Molly's) whose every request failed with
 * `dns error: No address associated with hostname` while the server was fine. That message alone
 * cannot tell apart: a VPN / tracker blocker (DuckDuckGo App Tracking Protection) eating DNS, a
 * Private DNS server that fails, or a network without an IPv4 route (Android then never asks for
 * the A record, and our hostnames have no AAAA record).
 *
 * So when the app goes offline or a request hits a DNS/connect error, one `NETDIAG {json}` line is
 * written to the app log (at most every [MIN_INTERVAL_MS]): which network is active, VPN on or off,
 * Private DNS mode and the DNS servers in use, whether the network has an IPv4 and an IPv6 default
 * route, and what our hostnames resolve to — via the normal lookup and via explicit A / AAAA
 * queries — plus a control host. The line ships with the next live-log upload, which itself falls
 * back to the server's fixed IP ([FallbackDns]) when the name cannot be resolved.
 */
object NetDiag {
    const val HOMESERVER_HOST = "mx.chagai.website"
    const val SITE_HOST = "chagai.website"
    /** Only to tell "DNS broken for everything" from "broken for our names". */
    private const val CONTROL_HOST = "www.google.com"
    private const val MIN_INTERVAL_MS = 2 * 60 * 1000L
    private const val QUERY_TIMEOUT_MS = 5_000L

    /** The server's fixed public IPv4. Used ONLY by the log upload when DNS fails; TLS is still checked against the name. */
    val FALLBACK_IPS: Map<String, String> = mapOf(SITE_HOST to "65.21.15.84", HOMESERVER_HOST to "65.21.15.84")

    @Volatile private var lastRunAt = 0L
    private val executor = Executors.newSingleThreadExecutor { r -> Thread(r, "chagai-netdiag").apply { isDaemon = true } }

    /** True for log lines that mean "could not reach the server". */
    fun isNetworkFailure(message: String, t: Throwable?): Boolean {
        val text = buildString {
            append(message)
            var c = t
            var depth = 0
            while (c != null && depth < 6) {
                append(' ').append(c.javaClass.simpleName).append(' ').append(c.message)
                c = c.cause
                depth++
            }
        }
        return text.startsWith("Sync state=Offline") ||
            text.contains("dns error", ignoreCase = true) ||
            text.contains("UnknownHost") ||
            text.contains("Unable to resolve host") ||
            text.contains("ServerUnreachable") ||
            text.contains("error sending request")
    }

    /** Writes one NETDIAG line in the background, rate-limited. */
    fun trigger(context: Context, reason: String) {
        val now = System.currentTimeMillis()
        if (now - lastRunAt < MIN_INTERVAL_MS) return
        lastRunAt = now
        val app = context.applicationContext
        executor.execute {
            runCatching {
                val json = snapshot(app, reason)
                Timber.w("NETDIAG %s", json.toString())
            }.onFailure { Timber.w(it, "NETDIAG failed") }
        }
    }

    /** Blocking; call off the main thread. */
    fun snapshot(context: Context, reason: String): JSONObject = JSONObject().apply {
        put("t", Instant.now().toString())
        put("reason", reason)
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
        if (cm != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            val active = cm.activeNetwork
            put("active", active?.let { describe(cm, it) } ?: JSONObject.NULL)
            put("networks", JSONArray().apply {
                @Suppress("DEPRECATION")
                cm.allNetworks.filter { it != active }.forEach { put(describe(cm, it)) }
            })
            put("vpnActive", @Suppress("DEPRECATION") cm.allNetworks.any { cm.getNetworkCapabilities(it)?.hasTransport(NetworkCapabilities.TRANSPORT_VPN) == true })
            put("restrictBackgroundData", cm.restrictBackgroundStatus)
        }
        put("privateDnsMode", runCatching { Settings.Global.getString(context.contentResolver, "private_dns_mode") }.getOrNull() ?: JSONObject.NULL)
        put("privateDnsSpecifier", runCatching { Settings.Global.getString(context.contentResolver, "private_dns_specifier") }.getOrNull() ?: JSONObject.NULL)
        put("lookup", JSONObject().apply {
            listOf(HOMESERVER_HOST, SITE_HOST, CONTROL_HOST).forEach { put(it, systemLookup(it)) }
        })
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            put("explicit", JSONObject().apply {
                put("$HOMESERVER_HOST/A", rawQuery(HOMESERVER_HOST, DnsResolver.TYPE_A))
                put("$HOMESERVER_HOST/AAAA", rawQuery(HOMESERVER_HOST, DnsResolver.TYPE_AAAA))
                put("$CONTROL_HOST/A", rawQuery(CONTROL_HOST, DnsResolver.TYPE_A))
            })
        }
    }

    private fun describe(cm: ConnectivityManager, network: Network): JSONObject = JSONObject().apply {
        val caps = cm.getNetworkCapabilities(network)
        val lp: LinkProperties? = cm.getLinkProperties(network)
        put("transports", JSONArray().apply {
            if (caps != null) {
                listOf(
                    NetworkCapabilities.TRANSPORT_WIFI to "wifi",
                    NetworkCapabilities.TRANSPORT_CELLULAR to "cellular",
                    NetworkCapabilities.TRANSPORT_VPN to "vpn",
                    NetworkCapabilities.TRANSPORT_ETHERNET to "ethernet",
                    NetworkCapabilities.TRANSPORT_BLUETOOTH to "bluetooth",
                ).forEach { (k, name) -> if (caps.hasTransport(k)) put(name) }
            }
        })
        if (caps != null) {
            put("internet", caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET))
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) put("validated", caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED))
            put("notVpn", caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN))
        }
        if (lp != null) {
            put("iface", lp.interfaceName ?: JSONObject.NULL)
            put("dns", JSONArray().apply { lp.dnsServers.forEach { put(it.hostAddress) } })
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                put("privateDnsActive", lp.isPrivateDnsActive)
                put("privateDnsServer", lp.privateDnsServerName ?: JSONObject.NULL)
            }
            put("v4DefaultRoute", lp.routes.any { it.isDefaultRoute && it.destination.address is Inet4Address })
            put("v6DefaultRoute", lp.routes.any { it.isDefaultRoute && it.destination.address is Inet6Address })
            put("v4Addr", lp.linkAddresses.any { it.address is Inet4Address })
            put("v6GlobalAddr", lp.linkAddresses.any { it.address is Inet6Address && !it.address.isLinkLocalAddress })
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) put("nat64", lp.nat64Prefix?.toString() ?: JSONObject.NULL)
        }
    }

    private fun systemLookup(host: String): JSONObject = JSONObject().apply {
        val start = System.nanoTime()
        try {
            val all = InetAddress.getAllByName(host)
            put("ok", true)
            put("v4", JSONArray().apply { all.filterIsInstance<Inet4Address>().forEach { put(it.hostAddress) } })
            put("v6", JSONArray().apply { all.filterIsInstance<Inet6Address>().forEach { put(it.hostAddress) } })
        } catch (e: Exception) {
            put("ok", false)
            put("error", "${e.javaClass.simpleName}: ${e.message}")
            e.cause?.let { put("cause", "${it.javaClass.simpleName}: ${it.message}") }
        }
        put("ms", (System.nanoTime() - start) / 1_000_000)
    }

    /** Explicit A / AAAA query on the default network, so "the A record was never asked for" becomes visible. */
    private fun rawQuery(host: String, type: Int): JSONObject {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return JSONObject().put("skipped", "sdk")
        val result = AtomicReference<JSONObject>(JSONObject().put("ok", false).put("error", "timeout"))
        val latch = CountDownLatch(1)
        val signal = CancellationSignal()
        val start = System.nanoTime()
        try {
            DnsResolver.getInstance().query(
                null,
                host,
                type,
                DnsResolver.FLAG_EMPTY,
                { it.run() },
                signal,
                object : DnsResolver.Callback<List<InetAddress>> {
                    override fun onAnswer(answer: List<InetAddress>, rcode: Int) {
                        result.set(JSONObject().put("ok", answer.isNotEmpty()).put("rcode", rcode)
                            .put("addrs", JSONArray().apply { answer.forEach { put(it.hostAddress) } }))
                        latch.countDown()
                    }

                    override fun onError(error: DnsResolver.DnsException) {
                        result.set(JSONObject().put("ok", false).put("error", "DnsException code=${error.code}: ${error.message}"))
                        latch.countDown()
                    }
                },
            )
            if (!latch.await(QUERY_TIMEOUT_MS, TimeUnit.MILLISECONDS)) signal.cancel()
        } catch (e: Exception) {
            result.set(JSONObject().put("ok", false).put("error", "${e.javaClass.simpleName}: ${e.message}"))
        }
        return result.get().put("ms", (System.nanoTime() - start) / 1_000_000)
    }

    /**
     * DNS for the live-log upload only: the system lookup first; if that fails for one of our own
     * names, the server's fixed IP. Certificate checks are unchanged (still against the hostname),
     * so this cannot be abused to talk to anyone else.
     */
    object FallbackDns : Dns {
        @Volatile var lastUsedFallback = false

        override fun lookup(hostname: String): List<InetAddress> {
            return try {
                Dns.SYSTEM.lookup(hostname).also { lastUsedFallback = false }
            } catch (e: UnknownHostException) {
                val ip = FALLBACK_IPS[hostname] ?: throw e
                lastUsedFallback = true
                Timber.w("LiveLogs: DNS lookup of %s failed (%s), using the fixed server IP", hostname, e.message)
                listOf(InetAddress.getByAddress(hostname, ip.split('.').map { it.toInt().toByte() }.toByteArray()))
            }
        }
    }
}
