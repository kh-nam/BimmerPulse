package com.bimmerpulse.ui.common

import androidx.compose.runtime.compositionLocalOf
import com.bimmerpulse.domain.model.UnitSettings

/** The units the user chose (provided once by `MainActivity`): screens show their values in them. */
val LocalUnits = compositionLocalOf { UnitSettings() }
