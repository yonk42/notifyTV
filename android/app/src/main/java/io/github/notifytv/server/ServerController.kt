package io.github.notifytv.server

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.util.Log
import io.github.notifytv.BuildConfig
import io.github.notifytv.data.SettingsRepository
import io.github.notifytv.model.ServerStatus
import io.github.notifytv.overlay.NotificationPresenter
import io.github.notifytv.security.PairingManager
import io.ktor.server.cio.CIO
import io.ktor.server.engine.embeddedServer
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.net.Inet4Address
import java.net.NetworkInterface

private const val TAG = "NotifyTV"

/**
 * Owns the embedded HTTP server and mDNS advertisement. Started/stopped by NotifyService.
 * Restarts itself when the configured port changes while running.
 */
class ServerController(
    context: Context,
    private val settings: SettingsRepository,
    private val pairing: PairingManager,
    private val presenter: NotificationPresenter,
) {
    private val appContext = context.applicationContext
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val _status = MutableStateFlow(ServerStatus())
    val status: StateFlow<ServerStatus> = _status.asStateFlow()

    private var job: Job? = null
    private val fetcher = KtorImageFetcher()

    private val deps by lazy {
        ServerDeps(
            presenter = presenter,
            pairing = pairing,
            settings = settings::current,
            deviceId = settings::deviceId,
            deviceName = settings::deviceName,
            appVersion = BuildConfig.VERSION_NAME,
            decoder = AndroidImageDecoder(),
            fetcher = fetcher,
            log = { msg, e -> if (e != null) Log.w(TAG, msg, e) else Log.i(TAG, msg) },
        )
    }

    @Synchronized
    fun start() {
        if (job?.isActive == true) return
        job = scope.launch {
            settings.settings.map { it.port }.distinctUntilChanged().collectLatest { runServer(it) }
        }
    }

    @Synchronized
    fun stop() {
        job?.cancel()
        job = null
        _status.value = ServerStatus(port = _status.value.port)
    }

    private suspend fun runServer(port: Int) {
        var server: io.ktor.server.engine.EmbeddedServer<*, *>? = null
        var nsd: NsdRegistration? = null
        try {
            server = embeddedServer(CIO, port = port, host = "0.0.0.0") { notifyTvModule(deps) }
            server.start(wait = false)
            Log.i(TAG, "HTTP server listening on :$port")
            _status.value = ServerStatus(running = true, port = port, addresses = lanAddresses())
            nsd = registerMdns(port)
            awaitCancellation()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "Could not start HTTP server on port $port", e)
            _status.value = ServerStatus(running = false, port = port, error = e.message ?: e.javaClass.simpleName)
            awaitCancellation()
        } finally {
            withContext(NonCancellable) {
                nsd?.unregister()
                runCatching { server?.stop(gracePeriodMillis = 0, timeoutMillis = 1000) }
            }
        }
    }

    private suspend fun registerMdns(port: Int): NsdRegistration? = try {
        val name = settings.deviceName()
        val info = NsdServiceInfo().apply {
            serviceName = name
            serviceType = "_notifytv._tcp"
            this.port = port
            setAttribute("id", settings.deviceId())
            setAttribute("api", "1")
            setAttribute("name", name)
        }
        val manager = appContext.getSystemService(Context.NSD_SERVICE) as NsdManager
        val listener = object : NsdManager.RegistrationListener {
            override fun onServiceRegistered(info: NsdServiceInfo) { Log.i(TAG, "mDNS registered as ${info.serviceName}") }
            override fun onRegistrationFailed(info: NsdServiceInfo, errorCode: Int) { Log.w(TAG, "mDNS registration failed: $errorCode") }
            override fun onServiceUnregistered(info: NsdServiceInfo) = Unit
            override fun onUnregistrationFailed(info: NsdServiceInfo, errorCode: Int) { Log.w(TAG, "mDNS unregistration failed: $errorCode") }
        }
        manager.registerService(info, NsdManager.PROTOCOL_DNS_SD, listener)
        NsdRegistration(manager, listener)
    } catch (e: Exception) {
        Log.w(TAG, "mDNS advertisement unavailable", e)
        null
    }

    private class NsdRegistration(val manager: NsdManager, val listener: NsdManager.RegistrationListener) {
        fun unregister() {
            runCatching { manager.unregisterService(listener) }
        }
    }

    private fun lanAddresses(): List<String> = runCatching {
        NetworkInterface.getNetworkInterfaces().toList()
            .filter { it.isUp && !it.isLoopback }
            .flatMap { it.inetAddresses.toList() }
            .filterIsInstance<Inet4Address>()
            .filter { !it.isLoopbackAddress }
            .mapNotNull { it.hostAddress }
    }.getOrDefault(emptyList())
}
