package com.aether.core.crypto.prekey

import java.io.IOException

/** In-memory key server double: tracks inventory exactly like the real server would. */
class FakePreKeyServer : PreKeyServerApi {
    val oneTime = mutableMapOf<Int, OneTimePreKeyPublic>()
    val kyber = mutableMapOf<Int, KyberPreKeyPublic>()
    var signed: SignedPreKeyPublic? = null
    var lastResort: KyberPreKeyPublic? = null
    val uploads = mutableListOf<PreKeyUpload>()
    var failUploads: Boolean = false

    override suspend fun getPreKeyStatus() = ServerPreKeyStatus(oneTime.size, kyber.size, signed?.id)

    override suspend fun uploadPreKeys(upload: PreKeyUpload) {
        if (failUploads) throw IOException("network down")
        uploads += upload
        upload.signedPreKey?.let { signed = it }
        upload.lastResortKyberPreKey?.let { lastResort = it }
        upload.oneTimePreKeys.forEach { oneTime[it.id] = it }
        upload.kyberPreKeys.forEach { kyber[it.id] = it }
    }

    /** Simulates [n] bundle fetches by other users. */
    fun consume(n: Int) {
        oneTime.keys.take(n).forEach { oneTime.remove(it) }
        kyber.keys.take(n).forEach { kyber.remove(it) }
    }
}
