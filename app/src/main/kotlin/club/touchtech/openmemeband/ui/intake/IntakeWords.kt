package club.touchtech.openmemeband.ui.intake

import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.protocol.intake.IntakeKind

@get:StringRes
internal val IntakeKind.title: Int
    get() = when (this) {
        IntakeKind.COFFEE -> R.string.intake_coffee
        IntakeKind.DRINK -> R.string.intake_drink
        IntakeKind.MEAL -> R.string.intake_meal
        IntakeKind.MEDICINE -> R.string.intake_medicine
    }

@get:DrawableRes
internal val IntakeKind.icon: Int
    get() = when (this) {
        IntakeKind.COFFEE -> R.drawable.ic_local_cafe
        IntakeKind.DRINK -> R.drawable.ic_local_bar
        IntakeKind.MEAL -> R.drawable.ic_restaurant
        IntakeKind.MEDICINE -> R.drawable.ic_medication
    }
