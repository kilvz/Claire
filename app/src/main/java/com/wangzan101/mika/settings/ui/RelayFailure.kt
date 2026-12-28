package com.wangzan101.mika.settings.ui

import com.wangzan101.mika.core.remote.RelayGateway

/** Why pairing failed: the gateway rejected the pairing code, the gateway rate-limited, or something else (couldn't connect, gateway returned another error). */
enum class RelayFailure { PairingRejected, PairingRateLimited, Generic }

/**
 * In the "pairing" step, the reasons the gateway states explicitly each get their own message: 401/403 with invalid_pairing_code means the pairing code was rejected, access_denied means pairing too frequently;
 * Unreachable, other gateway errors, or unexpected response content all fall back to the generic failure. Failures of toggle, unpair and similar operations always use the generic message and are unaffected.
 */
internal fun relayFailure(pairing: Boolean, e: Throwable): RelayFailure {
    val failure = e as? RelayGateway.Failure ?: return RelayFailure.Generic
    return when {
        !pairing -> RelayFailure.Generic
        failure.unauthorized -> RelayFailure.PairingRejected
        failure.rateLimited -> RelayFailure.PairingRateLimited
        else -> RelayFailure.Generic
    }
}
