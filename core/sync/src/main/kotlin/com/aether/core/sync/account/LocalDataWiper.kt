package com.aether.core.sync.account

import android.content.Context
import android.content.Intent
import android.os.Process
import com.aether.core.common.dispatchers.AetherDispatchers
import com.aether.core.common.log.SafeLogger
import java.io.File
import java.io.IOException
import java.security.GeneralSecurityException
import java.security.KeyStore
import kotlinx.coroutines.withContext

/** Erases every trace of the account on this installation once the server has deleted it. */
fun interface LocalDataWiper {
    suspend fun wipe()
}

/** Deletes the app's Android Keystore entries. */
fun interface KeystoreEraser {
    /** Returns how many entries were deleted. */
    fun eraseAll(): Int
}

/** The platform Android Keystore: every alias of this app (the hardware master keys and any per-feature key). */
object AndroidKeystoreEraser : KeystoreEraser {
    private const val PROVIDER = "AndroidKeyStore"

    override fun eraseAll(): Int {
        val keyStore = KeyStore.getInstance(PROVIDER).apply { load(null) }
        val aliases = keyStore.aliases().toList()
        aliases.forEach(keyStore::deleteEntry)
        return aliases.size
    }
}

/**
 * The local half of account deletion (gap G18):
 *
 * 1. Deletes every Android Keystore entry of the app. The hardware master keys wrap the SQLCipher passphrase and the
 *    identity, prekey, session and account stores, so those files are unreadable from this point on even before
 *    they are removed (crypto-shredding).
 * 2. Deletes the app's private storage: every directory under the data directory except the read-only `lib` link,
 *    i.e. the Room/SQLCipher and WorkManager databases, shared preferences and DataStore files, the media workspace
 *    and crypto blobs under `files/`, caches and `no_backup/`; plus app-specific external files and caches.
 * 3. Relaunches the app in a fresh process ([restart]); with no account record it starts at onboarding. A fresh
 *    process is the only safe way to drop the open database, DataStore and WorkManager handles of this one.
 */
class AndroidLocalDataWiper(
    private val context: Context,
    private val dispatchers: AetherDispatchers,
    private val keystore: KeystoreEraser = AndroidKeystoreEraser,
    private val restart: (Context) -> Unit = ::relaunch,
) : LocalDataWiper {
    override suspend fun wipe() {
        withContext(dispatchers.io) {
            val keys = try {
                keystore.eraseAll()
            } catch (e: GeneralSecurityException) {
                SafeLogger.w(TAG, e) { "keystore entries not erased" }
                0
            } catch (e: IOException) {
                SafeLogger.w(TAG, e) { "keystore entries not erased" }
                0
            }
            val failed = storageRoots().count { !it.deleteRecursively() }
            SafeLogger.i(TAG) { "local data wiped (keys=$keys, incomplete=$failed)" }
        }
        restart(context)
    }

    /** Everything the app may have written, in deletion order. */
    internal fun storageRoots(): List<File> {
        val data = context.dataDir.listFiles().orEmpty().filter { it.name != KEEP_LIB }
        val external = context.getExternalFilesDirs(null).filterNotNull() + context.externalCacheDirs.filterNotNull()
        return data + external
    }

    companion object {
        private const val TAG = "LocalDataWiper"
        private const val KEEP_LIB = "lib"

        /** Starts the launcher activity in a new task and ends this process. */
        fun relaunch(context: Context) {
            val launch = context.packageManager.getLaunchIntentForPackage(context.packageName)
            launch?.component?.let { context.startActivity(Intent.makeRestartActivityTask(it)) }
            Process.killProcess(Process.myPid())
        }
    }
}
