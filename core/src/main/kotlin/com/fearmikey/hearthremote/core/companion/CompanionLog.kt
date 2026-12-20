package com.fearmikey.hearthremote.core.companion

/** Optional debug log for the Companion stack (the app routes it to logcat in debug builds). */
object CompanionLog {
    @Volatile
    var sink: ((String) -> Unit)? = null

    fun d(msg: String) {
        sink?.invoke(msg)
    }
}
