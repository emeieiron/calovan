package xyz.mcxross.flare.feature.trade

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Bridge between Swift universal links / URL schemes and the shared Compose room invite flow. */
object IosRoomInviteBridge {
  private val mutablePendingInvite = MutableStateFlow<RoomInvite?>(null)
  val pendingInvite: StateFlow<RoomInvite?> = mutablePendingInvite.asStateFlow()

  fun handleUrl(urlString: String): Boolean {
    val parsed = parseRoomInvite(urlString) ?: return false
    mutablePendingInvite.value = parsed
    return true
  }

  fun consumePendingInvite() {
    mutablePendingInvite.value = null
  }
}
