package app.paceon.core.data

import android.util.LruCache
import app.paceon.core.network.PaceonApi
import app.paceon.core.network.TokenStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import retrofit2.HttpException
import javax.inject.Inject
import javax.inject.Singleton

private const val PHOTO_CACHE_BYTES = 4 * 1024 * 1024

/**
 * Profile photos, cached per signed-in account: visibility depends on who asks, so another account
 * never sees this account's cached photos. Changing one's own photo goes through [forget].
 */
@Singleton
internal class PhotoCache @Inject constructor(private val api: PaceonApi, private val tokenStore: TokenStore) {
    private val photos = object : LruCache<String, ByteArray>(PHOTO_CACHE_BYTES) {
        override fun sizeOf(key: String, value: ByteArray) = value.size
    }
    private var owner: String? = null

    /** Photo bytes, or null when the user has none or it is not visible. Throws [AccountException]. */
    suspend fun get(userId: String): ByteArray? {
        val asker = tokenStore.session.value?.userId
        if (asker != owner) photos.evictAll().also { owner = asker }
        photos.get(userId)?.let { return it }
        val photo = serverCall { photoOrNull(api, userId) }
        if (photo != null && tokenStore.session.value?.userId == asker && owner == asker) photos.put(userId, photo)
        return photo
    }

    fun forget(userId: String) {
        photos.remove(userId)
    }
}

/** A user's photo bytes, or null when there is none or it is not visible. */
private suspend fun photoOrNull(api: PaceonApi, userId: String): ByteArray? = try {
    api.photo(userId).use { withContext(Dispatchers.IO) { it.bytes() } }
} catch (e: HttpException) {
    if (e.code() == 404) null else throw e
}
