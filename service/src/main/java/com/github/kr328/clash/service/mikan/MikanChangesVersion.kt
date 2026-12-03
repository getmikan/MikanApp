package com.github.kr328.clash.service.mikan

/**
 * X-Mikan-Conn as a mikan panel writes it (mikan #303 §4.2): `<counter>.<fingerprint>`. The
 * counter is the panel's own, moved by a change of what anyone's clients connect to; the
 * fingerprint is of the servers the answer held. Two versions with one fingerprint stand for the
 * same servers, whatever their counters.
 */
internal data class MikanChangesVersion(val counter: Long, val fingerprint: String) {
    companion object {
        // The panel's serve.ParseConnVersion: a number with no sign or leading zero, a dot, 16 lowercase hex.
        private val form = Regex("^(0|[1-9][0-9]{0,18})\\.([0-9a-f]{16})$")

        /** null for no version, and for one of another form. */
        fun parse(raw: String?): MikanChangesVersion? {
            val match = raw?.let(form::matchEntire) ?: return null
            val counter = match.groupValues[1].toLongOrNull() ?: return null
            return MikanChangesVersion(counter, match.groupValues[2])
        }
    }
}
