package com.github.kr328.clash.service.mikan

import android.app.Service
import com.github.kr328.clash.service.clash.module.Module
import kotlinx.coroutines.awaitCancellation

/**
 * Reach reports (mikan #304): while the VPN runs, sends what [MikanReach] gathered to the active
 * profile's panel (`POST app/reach`) in batches, at the panel's pace.
 *
 * Skeleton: work package B fills it in (see the client contract).
 */
class MikanReachModule(service: Service) : Module<Unit>(service) {
    override suspend fun run() {
        awaitCancellation()
    }
}
