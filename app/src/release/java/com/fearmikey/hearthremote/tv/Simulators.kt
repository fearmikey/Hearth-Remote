package com.fearmikey.hearthremote.tv

import com.fearmikey.hearthremote.core.api.AppleTv

/**
 * Release builds have no Apple TV simulator: everything here is a no-op. The debug source set
 * (`src/debug/.../Simulators.kt`) provides the Demo Apple TV with the same API.
 */
@Suppress("UNUSED_PARAMETER", "FunctionOnlyReturningConstant")
object Simulators {
    fun backendFor(host: String): TvBackend? = null

    fun demoDevice(): AppleTv? = null

    fun pinHint(host: String): String? = null
}
