package com.github.kr328.clash.service.mikan

/**
 * The network fields of a reach report from what the system tells of the network in use, with no
 * location permission (mikan #304 §2, contract 4.6). On a mobile network: the operator's code
 * and name and the country. On Wi-Fi, Ethernet or an unknown network: the country only, since the
 * SIM's operator is not the network the traffic takes. Never a region, an address or an identifier.
 */
internal object MikanNetworkMapping {
    /** The kind of network the traffic leaves the device through. */
    enum class Transport { Cellular, Wifi, Unknown }

    private const val MAX_OPERATOR_NAME = 64
    private val operatorCode = Regex("^[0-9]{5,6}$")
    private val countryCode = Regex("^[A-Za-z]{2}$")

    /**
     * [operatorCode] is TelephonyManager's `networkOperator` (MCC and MNC, "25001"), [operatorName]
     * its `networkOperatorName`, [countryIso] its `networkCountryIso`. null when nothing is known.
     */
    fun of(transport: Transport, operatorCode: String?, operatorName: String?, countryIso: String?): MikanNetwork? {
        val country = countryOf(countryIso)
        val network = if (transport == Transport.Cellular) {
            val code = codeOf(operatorCode)
            MikanNetwork(mcc = code?.first, mnc = code?.second, operator = nameOf(operatorName), country = country)
        } else {
            MikanNetwork(country = country)
        }
        return network.takeIf { it != MikanNetwork() }
    }

    /** "25001" → ("250", "01"): the MCC is 3 digits, the MNC the rest; null for any other shape. */
    fun codeOf(raw: String?): Pair<String, String>? {
        val code = raw?.trim()?.takeIf { operatorCode.matches(it) } ?: return null
        return code.substring(0, 3) to code.substring(3)
    }

    private fun nameOf(raw: String?): String? {
        val name = raw?.filterNot { it.isISOControl() }?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        if (name.codePointCount(0, name.length) <= MAX_OPERATOR_NAME) return name
        return name.substring(0, name.offsetByCodePoints(0, MAX_OPERATOR_NAME)).trimEnd()
    }

    private fun countryOf(raw: String?): String? =
        raw?.trim()?.takeIf { countryCode.matches(it) }?.uppercase()
}
