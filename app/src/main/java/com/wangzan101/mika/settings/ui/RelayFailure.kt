package com.wangzan101.mika.settings.ui

import com.wangzan101.mika.core.remote.RelayGateway

/**Reason for pairing failure: The gateway rejected the pairing code, or it was not connected to the gateway at all.*/
enum class RelayFailure { PairingRejected, Generic }

/**
 *Only when the gateway explicitly rejects (401/403) in the "pairing" step is the pairing code problem considered; if the connection cannot be connected, the gateway returns other errors, or the returned content is incorrect, it will fail as a general failure.。
 *When operations such as switching on and off and unpairing fail, the general prompt will be displayed and will not be affected.。
 */
internal fun relayFailure(pairing: Boolean, e: Throwable): RelayFailure =
    if (pairing && e is RelayGateway.Failure && e.unauthorized) RelayFailure.PairingRejected else RelayFailure.Generic
