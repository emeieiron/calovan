package xyz.mcxross.flare.feature.trade

import androidx.compose.runtime.Composable

@Composable expect fun rememberRoomVoiceController(): RoomVoiceController

@Composable expect fun RoomAudioBackgroundEffect(room: TradeRoomState?)
