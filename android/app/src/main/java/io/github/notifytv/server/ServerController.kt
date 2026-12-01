package io.github.notifytv.server

import io.github.notifytv.model.ServerStatus
import kotlinx.coroutines.flow.StateFlow

/** Owns the embedded HTTP server and mDNS advertisement. Started/stopped by NotifyService. */
class ServerController(/* backend agent decides constructor params */) {
    val status: StateFlow<ServerStatus> = TODO("backend agent")

    fun start(): Unit = TODO("backend agent")

    fun stop(): Unit = TODO("backend agent")
}
