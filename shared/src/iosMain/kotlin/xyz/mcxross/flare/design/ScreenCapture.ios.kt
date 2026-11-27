package xyz.mcxross.flare.design

import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheetProperties
import androidx.compose.runtime.Composable

/** iOS offers apps no way to block screenshots, so there's nothing to do here. */
@Composable actual fun ProtectFromScreenCapture() = Unit

@OptIn(ExperimentalMaterial3Api::class)
internal actual fun flareSheetProperties(
  dismissible: Boolean,
  secure: Boolean,
): ModalBottomSheetProperties =
  ModalBottomSheetProperties(
    shouldDismissOnBackPress = dismissible,
    shouldDismissOnClickOutside = dismissible,
  )
