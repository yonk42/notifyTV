package io.github.notifytv.data

import android.content.Context
import io.github.notifytv.model.PairedClient
import kotlinx.coroutines.flow.Flow

/** Persists the list of paired clients. */
class ClientStore(context: Context) {
    val clients: Flow<List<PairedClient>> = TODO("backend agent")

    suspend fun add(client: PairedClient): Unit = TODO("backend agent")

    suspend fun findByTokenHash(tokenHash: String): PairedClient? = TODO("backend agent")

    /** Updates lastSeenMillis. */
    suspend fun touch(clientId: String): Unit = TODO("backend agent")

    suspend fun revoke(clientId: String): Unit = TODO("backend agent")
}
