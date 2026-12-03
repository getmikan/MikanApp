package com.github.kr328.clash.service.mikan

import android.content.Context
import com.github.kr328.clash.service.data.ImportedDao
import com.github.kr328.clash.service.model.Profile
import com.github.kr328.clash.service.store.ServiceStore
import com.github.kr328.clash.service.util.importedDir
import java.io.File
import java.util.UUID

/**
 * The active profile when a mikan panel serves it: what the background work of mikan #303 and
 * #304 (connection changes, reach reports, their refreshes) acts on. Only an imported URL profile
 * whose last download carried X-Mikan-* headers, with a link that can have app endpoints.
 */
internal class MikanRefreshTarget private constructor(
    val uuid: UUID,
    /** The subscription link: it carries the token, never log it. */
    private val source: String,
    /** The profile's directory: `fetch-headers.json`, `subscription.yaml`, `config.yaml`. */
    val dir: File,
    val panel: MikanPanel,
    val api: MikanApi,
) {
    /** Tells targets apart: another profile, another link, or another connections' version. */
    val key: Key get() = Key(uuid, source, panel.connVersion)

    data class Key(val uuid: UUID, val source: String, val connVersion: String?) {
        // The link carries the token: a key that ends up in a log names its profile only.
        override fun toString(): String = "Key($uuid)"
    }

    companion object {
        /** null when the active profile is none, or not a mikan panel's. Database and disk: call on IO. */
        suspend fun active(context: Context, store: ServiceStore): MikanRefreshTarget? {
            val uuid = store.activeProfile ?: return null
            val imported = ImportedDao().queryByUUID(uuid) ?: return null
            if (imported.type != Profile.Type.Url) return null
            val dir = context.importedDir.resolve(uuid.toString())
            val panel = MikanPanel.read(dir) ?: return null
            val api = MikanApis.of(context, uuid, imported.source) ?: return null
            return MikanRefreshTarget(uuid, imported.source, dir, panel, api)
        }
    }
}
