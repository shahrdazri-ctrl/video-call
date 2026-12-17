package com.aether.core.media.transfer

import okhttp3.OkHttpClient

/**
 * Bound by `:app`: where the media service lives and which HTTP clients reach it.
 *  - [authenticatedClient] carries the device's bearer credentials (tus create/HEAD/PATCH/DELETE and URL signing).
 *  - [downloadClient] fetches signed download URLs; they authenticate themselves, so it must not attach credentials
 *    (and should share the connection pool / QUIC engine of the app's network stack).
 */
interface MediaTransferApi {
    /** Origin of the gateway, e.g. `https://chat.example.org` (no trailing slash). */
    val baseUrl: String
    val authenticatedClient: OkHttpClient
    val downloadClient: OkHttpClient
}
