package club.touchtech.openmemeband.ui.health

import android.graphics.Color
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.NonSkippableComposable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.features
import club.touchtech.openmemeband.ui.components.ListRow
import club.touchtech.openmemeband.ui.components.PushedScreen
import club.touchtech.openmemeband.ui.settings.BodyNote
import club.touchtech.openmemeband.ui.settings.SettingsCard
import club.touchtech.openmemeband.ui.theme.Omb
import club.touchtech.openmemeband.ui.theme.OpenMemeBandTheme
import club.touchtech.openmemeband.ui.theme.isAppDark

/** Android opens it from Health Connect, for who asks what this app does with health data. A window of its own, with the look chosen in the app. */
class HealthPrivacyActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            val settings by applicationContext.features.state.collectAsStateWithLifecycle()
            val dark = isAppDark(settings.themeMode)
            LaunchedEffect(dark) {
                enableEdgeToEdge(
                    SystemBarStyle.auto(Color.TRANSPARENT, Color.TRANSPARENT) { dark },
                    SystemBarStyle.auto(Color.argb(0xe6, 0xFF, 0xFF, 0xFF), Color.argb(0x80, 0x1b, 0x1b, 0x1b)) { dark },
                )
            }
            OpenMemeBandTheme(dark, settings.highContrast, settings.reduceMotion) {
                Box(Modifier.fillMaxSize().background(Omb.colors.surface).windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal))) {
                    HealthPrivacyPage(onBack = ::finish)
                }
            }
        }
    }
}

/** What stays, what comes in, what goes out and how to delete it. A change in any of these has to be told here too. */
@Composable
private fun HealthPrivacyPage(onBack: () -> Unit) {
    PushedScreen(stringResource(R.string.hc_privacy_title), onBack) {
        item {
            Told(
                R.string.hc_privacy_here_title, R.string.hc_privacy_here_band, R.string.hc_privacy_here_use, R.string.hc_privacy_here_omron, R.string.hc_privacy_here_cpap,
                R.string.hc_privacy_here_tv, R.string.hc_privacy_here_count, R.string.hc_privacy_here_written, R.string.hc_privacy_here_evenings, R.string.hc_privacy_here_intake, R.string.hc_privacy_here_moments, R.string.hc_privacy_here_home_tests, R.string.hc_privacy_here_sent, R.string.hc_privacy_here_night, R.string.hc_privacy_here_sounds, R.string.hc_privacy_here_nobody,
            ) {
                BodyNote(stringResource(R.string.hc_privacy_here_update, stringResource(R.string.tab_control), stringResource(R.string.upd_section)))
            }
        }
        item {
            Told(
                R.string.hc_privacy_in_title, R.string.hc_privacy_in_what, R.string.hcx_why_apart, R.string.hcx_why_kept, R.string.hc_privacy_in_when,
                R.string.hc_privacy_in_gone, R.string.hc_privacy_in_cpap,
            )
        }
        item {
            SettingsCard(stringResource(R.string.hc_privacy_out_title)) {
                Column {
                    Exit(R.string.h_hc_title, R.string.hc_privacy_out_hc)
                    Exit(R.string.traxk_drive_title, R.string.hc_privacy_out_drive)
                    Exit(R.string.hc_privacy_out_ai_title, R.string.hc_privacy_out_ai)
                    Exit(R.string.ask_ai_by_phone, R.string.hc_privacy_out_nano)
                    Exit(R.string.cpap_account, R.string.hc_privacy_out_cpap)
                    Exit(R.string.traxk_move_title, R.string.traxk_move_sub)
                    Exit(R.string.traxk_share_title, R.string.hc_privacy_out_share)
                    Exit(R.string.movers_map, R.string.hc_privacy_out_map)
                    Exit(R.string.hc_privacy_out_files_title, R.string.hc_privacy_out_files)
                }
            }
        }
        item {
            SettingsCard(stringResource(R.string.hc_privacy_erase_title)) {
                BodyNote(
                    stringResource(
                        R.string.hc_privacy_erase_here, stringResource(R.string.tab_control), stringResource(R.string.settings_data_hub_title),
                        stringResource(R.string.h_data_title), stringResource(R.string.traxk_delete_title),
                    ),
                )
                BodyNote(
                    stringResource(
                        R.string.hc_privacy_erase_copies, stringResource(R.string.h_hc_title), stringResource(R.string.hcx_others_title), stringResource(R.string.hcx_forget),
                    ),
                )
                BodyNote(
                    stringResource(
                        R.string.hc_privacy_erase_cpap, stringResource(R.string.cpap_title), stringResource(R.string.omron_forget), stringResource(R.string.cpap_sign_out),
                        stringResource(R.string.cpap_erase),
                    ),
                )
                BodyNote(stringResource(R.string.hc_privacy_erase_omron, stringResource(R.string.tab_control), stringResource(R.string.omron_forget)))
                BodyNote(
                    stringResource(
                        R.string.hc_privacy_erase_moments, stringResource(R.string.movers_title), stringResource(R.string.movers_erase), stringResource(R.string.movers_leave),
                    ),
                )
                BodyNote(stringResource(R.string.hc_privacy_erase_tv, stringResource(R.string.tv_title)))
                BodyNote(stringResource(R.string.hc_privacy_erase_home_tests, stringResource(R.string.home_tests_delete)))
                BodyNote(stringResource(R.string.hc_privacy_erase_sounds, stringResource(R.string.sounds_title)))
                BodyNote(stringResource(R.string.hc_privacy_erase_intake, stringResource(R.string.traxk_delete_cat_diary)))
                BodyNote(stringResource(R.string.hc_privacy_erase_evenings, stringResource(R.string.traxk_delete_cat_sleep)))
                BodyNote(stringResource(R.string.hc_privacy_erase_all))
                BodyNote(stringResource(R.string.hc_privacy_erase_there))
            }
        }
    }
}

@Composable
@NonSkippableComposable
private fun Told(@StringRes title: Int, @StringRes vararg notes: Int, more: @Composable () -> Unit = {}) = SettingsCard(stringResource(title)) {
    notes.forEach { BodyNote(stringResource(it)) }
    more()
}

/** One way out of the app, and what goes by it. */
@Composable
private fun Exit(@StringRes name: Int, @StringRes what: Int) = ListRow(stringResource(name), stringResource(what), margin = 0.dp)
