package io.github.notifytv.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import io.github.notifytv.model.PairedClient
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json

/** What pairing/auth needs from persistence; lets tests use an in-memory fake. */
interface ClientRegistry {
    suspend fun add(client: PairedClient)
    suspend fun findByTokenHash(tokenHash: String): PairedClient?

    /** Updates lastSeenMillis. */
    suspend fun touch(clientId: String)
}

private val Context.clientsDataStore: DataStore<Preferences> by preferencesDataStore(name = "clients")

@Serializable
private data class StoredClient(
    val id: String,
    val name: String,
    val tokenHash: String,
    val createdAt: Long,
    val lastSeen: Long? = null,
)

/** Persists the list of paired clients (JSON in a single preferences key). */
class ClientStore(context: Context) : ClientRegistry {
    private val appContext = context.applicationContext
    private val store get() = appContext.clientsDataStore
    private val json = Json { ignoreUnknownKeys = true }
    private val serializer = ListSerializer(StoredClient.serializer())

    val clients: Flow<List<PairedClient>> = appContext.clientsDataStore.data.map { decode(it[KEY]) }

    override suspend fun add(client: PairedClient) = mutate { it + client }

    override suspend fun findByTokenHash(tokenHash: String): PairedClient? =
        clients.first().firstOrNull { it.tokenHash == tokenHash }

    override suspend fun touch(clientId: String) {
        val now = System.currentTimeMillis()
        mutate { list -> list.map { if (it.id == clientId) it.copy(lastSeenMillis = now) else it } }
    }

    suspend fun revoke(clientId: String) = mutate { list -> list.filterNot { it.id == clientId } }

    private suspend fun mutate(transform: (List<PairedClient>) -> List<PairedClient>) {
        store.edit { prefs -> prefs[KEY] = encode(transform(decode(prefs[KEY]))) }
    }

    private fun decode(raw: String?): List<PairedClient> {
        if (raw.isNullOrEmpty()) return emptyList()
        return runCatching { json.decodeFromString(serializer, raw) }.getOrDefault(emptyList())
            .map { PairedClient(it.id, it.name, it.tokenHash, it.createdAt, it.lastSeen) }
    }

    private fun encode(list: List<PairedClient>): String = json.encodeToString(
        serializer,
        list.map { StoredClient(it.id, it.name, it.tokenHash, it.createdAtMillis, it.lastSeenMillis) },
    )

    private companion object {
        val KEY = stringPreferencesKey("clients_json")
    }
}
