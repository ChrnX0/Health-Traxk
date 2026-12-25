package club.touchtech.openmemeband.ui.omron

import android.os.Build
import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.health.ExternalRow
import club.touchtech.openmemeband.health.OwnReading
import club.touchtech.openmemeband.omron.OmronStep
import club.touchtech.openmemeband.omron.OmronTrouble
import club.touchtech.openmemeband.protocol.omron.BodyReading
import club.touchtech.openmemeband.protocol.omron.OmronModel
import club.touchtech.openmemeband.protocol.omron.OmronReading
import club.touchtech.openmemeband.protocol.omron.PressureReading
import club.touchtech.openmemeband.ui.settings.externalText
import club.touchtech.openmemeband.ui.workouts.dayName
import club.touchtech.openmemeband.ui.workouts.oneDecimal
import club.touchtech.openmemeband.ui.workouts.timeOfDay
import java.time.ZoneOffset

/** One text for each device, where the two aren't told in the same words. */
@StringRes
internal fun OmronModel.pick(@StringRes scale: Int, @StringRes monitor: Int): Int = if (this == OmronModel.SCALE) scale else monitor

@get:StringRes
internal val OmronModel.title: Int get() = pick(R.string.omron_scale, R.string.omron_monitor)

@get:DrawableRes
internal val OmronModel.icon: Int get() = if (this == OmronModel.SCALE) R.drawable.ic_monitor_weight else R.drawable.ic_monitor_heart

/** The one number that a measurement is known by: "82.4 kg", "118/76 mmHg". */
@Composable
internal fun OmronReading.figure(): String = when (this) {
    is BodyReading -> externalText("weight", kg, null)
    is PressureReading -> externalText("pressure", systolic.toDouble(), diastolic.toDouble())
}

/** All that a measurement says, with the name of each figure. What the device didn't measure is left out. */
@Composable
internal fun OmronReading.figures(): List<Pair<String, String>> = when (this) {
    is BodyReading -> listOfNotNull(
        stringResource(R.string.hcx_k_weight) to figure(),
        fat?.let { stringResource(R.string.hcx_k_body_fat) to externalText("body_fat", it, null) },
        muscle?.let { stringResource(R.string.omron_muscle) to externalText("body_fat", it, null) },
        visceral?.let { stringResource(R.string.omron_visceral) to stringResource(R.string.omron_visceral_level, it) },
        bmr?.let { stringResource(R.string.hcx_k_bmr) to externalText("bmr", it.toDouble(), null) },
        bmi?.let { stringResource(R.string.omron_bmi) to oneDecimal(it) },
    )
    is PressureReading -> listOf(
        stringResource(R.string.hcx_k_pressure) to figure(),
        stringResource(R.string.omron_pulse) to stringResource(R.string.today_bpm_value, pulse),
    )
}

/** What a list says beside [figure]. */
@Composable
internal fun OmronReading.beside(): String? = when (this) {
    is BodyReading -> fat?.let { stringResource(R.string.control_value, stringResource(R.string.hcx_k_body_fat), externalText("body_fat", it, null)) }
    is PressureReading -> (listOf(stringResource(R.string.today_bpm_value, pulse)) + inShort(irregular, badlyTaken).map { stringResource(it) }).joinToString("\u00A0· ")
}

/** What the monitor said of a blood pressure, in the few words that go with the number wherever it is shown. The page of the device has the whole of it, in [warnings]. */
@get:StringRes
internal val ExternalRow.inShort: List<Int> get() = inShort(irregular, badlyTaken)

private fun inShort(irregular: Boolean, badlyTaken: Boolean): List<Int> = listOfNotNull(R.string.bp_irregular.takeIf { irregular }, R.string.omron_flagged.takeIf { badlyTaken })

/** What the monitor noticed that makes a measurement doubtful, or worth telling a doctor. */
@get:StringRes
internal val PressureReading.warnings: List<Int>
    get() = listOfNotNull(
        R.string.omron_irregular.takeIf { irregular }, R.string.omron_moved.takeIf { moved }, R.string.omron_cuff.takeIf { !cuffWell }, R.string.omron_wrist.takeIf { !wristWell },
    )

/** "Today, 07:10", as the clock of the device said, wherever the phone is by now. */
@Composable
internal fun OwnReading<*>.moment(): String {
    val zone = ZoneOffset.ofTotalSeconds(tz)
    return stringResource(R.string.workouts_day_at, dayName(at, zone), timeOfDay(at, zone))
}

/** What the app is doing, beside a circle that turns. A percent that counted one by one would never let a screen reader finish. */
@Composable
internal fun OmronStep.title(model: OmronModel): String = when (this) {
    OmronStep.Looking -> stringResource(model.pick(R.string.omron_looking_scale, R.string.omron_looking_monitor))
    OmronStep.Connecting -> stringResource(R.string.bn_connecting)
    OmronStep.Asking -> stringResource(R.string.omron_asking)
    is OmronStep.Reading -> stringResource(R.string.omron_reading, if (of == 0) 0 else done * 10 / of * 10)
}

/** What the person has to do meanwhile. [pairing]: the "P" of the device has to blink. */
@Composable
internal fun OmronStep.todo(model: OmronModel, pairing: Boolean): String = stringResource(
    when (this) {
        OmronStep.Looking if pairing -> model.pick(R.string.omron_blink_scale, R.string.omron_blink_monitor)
        OmronStep.Looking -> model.pick(R.string.omron_step_press_scale, R.string.omron_step_press_monitor)
        OmronStep.Asking -> R.string.omron_asking_sub
        OmronStep.Connecting, is OmronStep.Reading -> R.string.omron_keep_near
    },
)

@get:StringRes
internal val OmronTrouble.title: Int
    get() = when (this) {
        OmronTrouble.BLUETOOTH_OFF -> R.string.bn_bluetooth_off
        OmronTrouble.NOT_ALLOWED -> R.string.omron_not_allowed
        OmronTrouble.LOCATION_OFF -> R.string.omron_location_off
        OmronTrouble.NO_SEARCH -> R.string.omron_no_search
        OmronTrouble.NOT_FOUND -> R.string.omron_not_found
        OmronTrouble.NOT_WAITING -> R.string.omron_not_waiting
        OmronTrouble.NOT_PAIRED -> R.string.omron_not_paired
        OmronTrouble.BOND_LOST -> R.string.omron_bond_lost
        OmronTrouble.ANOTHER_KEY -> R.string.omron_another_key
        OmronTrouble.LOST -> R.string.omron_lost
        OmronTrouble.SILENT -> R.string.omron_silent
        OmronTrouble.OTHER_MODEL -> R.string.omron_other_model
        OmronTrouble.NOT_KEPT -> R.string.omron_not_kept
        OmronTrouble.NOT_STORED -> R.string.omron_not_stored
    }

/** Why, or what the person can do about it. [name] is what the device calls itself, when it is another model. [pairing]: its "P" has to blink. */
@Composable
internal fun OmronTrouble.why(model: OmronModel, name: String? = null, pairing: Boolean = false): String = when (this) {
    OmronTrouble.BLUETOOTH_OFF -> stringResource(R.string.bn_bluetooth_off_sub)
    OmronTrouble.NOT_ALLOWED -> stringResource(if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) R.string.omron_not_allowed_sub else R.string.omron_not_allowed_place)
    OmronTrouble.LOCATION_OFF -> stringResource(R.string.omron_location_off_sub)
    OmronTrouble.NO_SEARCH -> stringResource(R.string.omron_no_search_sub)
    OmronTrouble.NOT_FOUND -> stringResource(if (pairing) R.string.omron_not_found_pairing else R.string.omron_not_found_sub)
    OmronTrouble.NOT_WAITING -> stringResource(R.string.omron_not_waiting_sub)
    OmronTrouble.NOT_PAIRED -> stringResource(R.string.omron_not_paired_sub)
    OmronTrouble.BOND_LOST -> stringResource(R.string.omron_bond_lost_sub)
    OmronTrouble.ANOTHER_KEY -> stringResource(R.string.omron_another_key_sub)
    OmronTrouble.LOST -> stringResource(R.string.omron_lost_sub)
    OmronTrouble.SILENT -> stringResource(R.string.omron_silent_sub)
    OmronTrouble.OTHER_MODEL -> if (name != null) stringResource(R.string.omron_other_model_named, name, model.code) else stringResource(R.string.omron_other_model_sub, model.code)
    OmronTrouble.NOT_KEPT -> stringResource(R.string.omron_not_kept_sub)
    OmronTrouble.NOT_STORED -> stringResource(R.string.cpap_not_stored_sub)
}
