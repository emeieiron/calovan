package xyz.mcxross.flare.design

import androidx.compose.runtime.Composable

@Composable expect fun rememberNotificationPermissionRequester(): () -> Unit
