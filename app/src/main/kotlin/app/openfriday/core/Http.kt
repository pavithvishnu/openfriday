package app.openfriday.core

import okhttp3.OkHttpClient

/** One HTTP client for the app: every part takes its own timeouts from here but shares connections and threads. */
object Http {
    private val shared by lazy { OkHttpClient() }
    fun builder(): OkHttpClient.Builder = shared.newBuilder()
}
