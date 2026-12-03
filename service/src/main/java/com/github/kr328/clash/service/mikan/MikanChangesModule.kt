package com.github.kr328.clash.service.mikan

import android.app.Service
import com.github.kr328.clash.service.clash.module.Module
import kotlinx.coroutines.awaitCancellation

/**
 * Connection changed (mikan #303 item 5): while the VPN runs, asks the active profile's panel
 * `GET app/changes` and, on a change, updates the subscription and applies it at once.
 *
 * Skeleton: work package B fills it in (see the client contract).
 */
class MikanChangesModule(service: Service) : Module<Unit>(service) {
    override suspend fun run() {
        awaitCancellation()
    }
}
