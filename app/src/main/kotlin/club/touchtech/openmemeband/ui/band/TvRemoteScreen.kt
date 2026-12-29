package club.touchtech.openmemeband.ui.band

import android.app.Application
import android.os.SystemClock
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.retain.retain
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.data.LinkState
import club.touchtech.openmemeband.features.FileJob
import club.touchtech.openmemeband.tv.FoundTv
import club.touchtech.openmemeband.tv.Pairing
import club.touchtech.openmemeband.tv.PairingTrouble
import club.touchtech.openmemeband.tv.RemoteState
import club.touchtech.openmemeband.tv.SavedTv
import club.touchtech.openmemeband.tv.TvBandApp
import club.touchtech.openmemeband.tv.TvFeature
import club.touchtech.openmemeband.tv.TvTrouble
import club.touchtech.openmemeband.tv.Tvs
import club.touchtech.openmemeband.ui.components.ChoiceRow
import club.touchtech.openmemeband.ui.components.EmptyCard
import club.touchtech.openmemeband.ui.components.Explain
import club.touchtech.openmemeband.ui.components.IconTile
import club.touchtech.openmemeband.ui.components.Indicator
import club.touchtech.openmemeband.ui.components.ListRow
import club.touchtech.openmemeband.ui.components.PillButton
import club.touchtech.openmemeband.ui.components.PushedScreen
import club.touchtech.openmemeband.ui.components.RowGroup
import club.touchtech.openmemeband.ui.components.SectionTitle
import club.touchtech.openmemeband.ui.components.StatusBanner
import club.touchtech.openmemeband.ui.components.Tone
import club.touchtech.openmemeband.ui.components.onPage
import club.touchtech.openmemeband.ui.components.saidWhenChanged
import club.touchtech.openmemeband.ui.control.TestingSeal
import club.touchtech.openmemeband.ui.features.FeaturesViewModel
import club.touchtech.openmemeband.ui.lists.RowIconButton
import club.touchtech.openmemeband.ui.nav.Route
import club.touchtech.openmemeband.ui.nav.nav
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

class TvRemoteViewModel(application: Application) : BandScreenViewModel(application) {
    internal val tv = hub.tv

    fun open() = if (tv.wrist.openOnBand()) say(R.string.traxk_band_opening) else sayAway()

    fun choose(id: String) {
        tv.tvs.choose(id)
        tv.remote.use()
    }

    fun remove(id: String) {
        tv.tvs.forget(id)
        if (tv.tvs.read().current == null) tv.remote.rest() else tv.remote.use()
    }
}

/**
 * What the page follows while it is in sight: what keeps the phone from any TV, which the shade may change with the page open, and the TV in use, whose
 * connection stays open. One that doesn't answer is tried again only when the person comes back or asks: each time takes some seconds.
 */
@Stable
internal class TvWatch(
    private val barredNow: suspend () -> TvTrouble?,
    private val hasTv: () -> Boolean,
    private val state: () -> RemoteState,
    private val use: () -> Unit,
    private val clock: () -> Long = SystemClock::elapsedRealtime,
) {
    constructor(tv: TvFeature) : this(
        { withContext(Dispatchers.IO) { tv.house.barred() } }, { tv.tvs.read().current != null }, { tv.remote.state.value }, { tv.remote.use() },
    )

    /** Whether it looked since the page opened. What was known of the TV before that is old. */
    var looked by mutableStateOf(false)
        private set
    var barred by mutableStateOf<TvTrouble?>(null)
        private set
    private val again = Channel<Unit>(Channel.CONFLATED)

    fun lookAgain() {
        again.trySend(Unit)
    }

    suspend fun follow() {
        var used: Long? = null
        while (true) {
            val no = barredNow()
            val now = clock()
            val state = state()
            when {
                no != null || !hasTv() -> used = null
                // The network came back before anybody saw that it was gone.
                used == null || (if (state is RemoteState.Failed) state.why.isOfThePhone else now - used >= STILL_HERE_MS) -> {
                    use()
                    used = now
                }
            }
            barred = no
            looked = true
            withTimeoutOrNull(LOOK_MS) { again.receive() }
        }
    }

    private companion object {
        const val LOOK_MS = 2_000L

        /** Well within the minute that the connection outlives its last use. */
        const val STILL_HERE_MS = 30_000L
    }
}

private val TvTrouble.isOfThePhone get() = this == TvTrouble.PERMISSION || this == TvTrouble.NO_NETWORK

/** The TVs that the band commands: pairing one, choosing which, what to do when it doesn't obey, and the band app that has the keys. */
@Composable
internal fun TvRemoteScreen(vm: TvRemoteViewModel = viewModel(), files: FacesAppsViewModel = viewModel(), features: FeaturesViewModel = viewModel()) {
    val navigator = nav
    val tv = vm.tv
    val changed by tv.tvs.changes.collectAsStateWithLifecycle()
    val tvs = remember(changed) { tv.tvs.read() }
    val state by tv.remote.state.collectAsStateWithLifecycle()
    val pairing by tv.pairer.state.collectAsStateWithLifecycle()
    val records by features.settingRecords.collectAsStateWithLifecycle()
    val apps by files.apps.collectAsStateWithLifecycle()
    val carried by files.bundled.collectAsStateWithLifecycle()
    val job by files.job.collectAsStateWithLifecycle()
    val jobFrom by files.jobFrom.collectAsStateWithLifecycle()
    val fileName by files.fileName.collectAsStateWithLifecycle()
    val link by vm.link.collectAsStateWithLifecycle()
    val proven = TvFeature.PROOF in records.proven
    val connected = link is LinkState.Connected
    val working = job is FileJob.Working
    val app = apps?.firstOrNull { it.packageName == TvBandApp.APP }
    val bundled = carried[OurApp.TV]
    var removing by rememberSaveable { mutableStateOf<String?>(null) }
    var removingApp by rememberSaveable { mutableStateOf(false) }
    CollectBandMessages(vm.messages)
    CollectBandMessages(files.messages)
    // The band's app list is read on demand; read it here so Install / Update show.
    LaunchedEffect(connected) { if (connected && apps == null) files.refresh() }

    val watch = remember(tv) { TvWatch(tv) }
    val owner = LocalLifecycleOwner.current
    LaunchedEffect(owner, watch) { owner.repeatOnLifecycle(Lifecycle.State.STARTED) { watch.follow() } }
    val way = retain { TvPairingWay(tv.pairer) }
    val pair = rememberNetworkWay {
        way.open()
        watch.lookAgain()
    }
    val allow = rememberNetworkWay { watch.lookAgain() }
    LaunchedEffect(pairing) {
        when (val p = pairing) {
            is Pairing.Done -> way.close()
            is Pairing.Failed -> if (p.why == PairingTrouble.PERMISSION || p.why == PairingTrouble.NO_NETWORK) watch.lookAgain()
            else -> Unit
        }
    }

    // Until the first look, what is known of the TV is from another time.
    val now = if (watch.looked) state else RemoteState.Connecting
    val trouble = watch.barred ?: (now as? RemoteState.Failed)?.why

    PushedScreen(stringResource(R.string.tv_title), onBack = { navigator.back() }, actions = { if (!proven) TestingSeal() }) {
        if (job != FileJob.Idle && jobFrom == Route.TvRemote) item(key = "job") { JobCard(job, fileName, files::clearResult) }
        if (tvs.current == null) {
            item(key = "none") { EmptyCard(stringResource(R.string.tv_none), stringResource(R.string.tv_intro)) }
            item(key = "pair") { PillButton(stringResource(R.string.tv_pair), pair, Modifier.fillMaxWidth(), large = true, icon = R.drawable.ic_add) }
        } else {
            if (trouble != null) item(key = "trouble") {
                TroubleBanner(trouble, allow, onAgain = { tv.remote.use() }) { tvs.current.let { way.ask(FoundTv(it.service, it.host, it.mac)) } }
            }
            item(key = "tvs") { TvGroup(tvs, now.takeUnless { trouble?.isOfThePhone == true }, onChoose = { vm.choose(it.id) }, onRemove = { removing = it.id }, onPair = pair) }
        }
        when {
            !connected -> item(key = "away") { ConnectFirstStateRow(stringResource(R.string.tv_needs_band)) }
            apps != null && app == null -> item(key = "install") {
                InstallCard(
                    bundled,
                    busy = working,
                    title = stringResource(R.string.tv_install_title),
                    body = stringResource(R.string.tv_install_body),
                    missing = stringResource(R.string.traxk_band_install_missing),
                ) { files.installBundled(bundled, Route.TvRemote) }
            }
            app != null -> {
                item(key = "open") {
                    PillButton(stringResource(R.string.traxk_band_show), vm::open, Modifier.fillMaxWidth(), large = true, enabled = !working, icon = R.drawable.ic_watch)
                }
                item(key = "app-title") { SectionTitle(stringResource(R.string.qrc_on_band)) }
                item(key = "app") {
                    BandAppGroup(
                        app, bundled,
                        enabled = !working,
                        onUpdate = { files.installBundled(bundled, Route.TvRemote) },
                        onRemove = { removingApp = true },
                        icon = R.drawable.ic_tv,
                        updateSub = stringResource(R.string.tv_update_sub),
                        removeSub = stringResource(R.string.tv_app_remove_sub),
                    )
                }
            }
        }
        item(key = "how") {
            Explain(
                *listOfNotNull(
                    stringResource(R.string.tv_how_path),
                    stringResource(R.string.tv_how_once),
                    stringResource(R.string.tv_how_hold),
                    stringResource(R.string.tv_how_standby),
                    stringResource(R.string.tv_how_open),
                    stringResource(R.string.tv_how_key),
                    stringResource(R.string.tv_how_unseen, stringResource(R.string.control_testing)).takeIf { !proven },
                ).toTypedArray(),
                modifier = Modifier.onPage(),
                label = stringResource(R.string.ux_how_it_works),
            )
        }
    }

    if (way.open && pairing !is Pairing.Done) TvPairingSheet(way, pairing, tvs.list, tv.house, watch.barred, allow)
    tvs.list.firstOrNull { it.id == removing }?.let { gone ->
        ConfirmDialog(
            question = stringResource(R.string.tv_remove_q, gone.name),
            confirm = stringResource(R.string.fa_remove),
            onConfirm = {
                removing = null
                vm.remove(gone.id)
            },
            onDismiss = { removing = null },
        )
    }
    if (removingApp && app != null) {
        ConfirmDialog(
            question = stringResource(R.string.tv_app_remove_q),
            confirm = stringResource(R.string.fa_remove),
            onConfirm = {
                removingApp = false
                files.uninstallApp(app, Route.TvRemote)
            },
            onDismiss = { removingApp = false },
        )
    }
}

/** The paired TVs, with how the one in use is. [state] is null while nobody can tell. */
@Composable
private fun TvGroup(tvs: Tvs, state: RemoteState?, onChoose: (SavedTv) -> Unit, onRemove: (SavedTv) -> Unit, onPair: () -> Unit) = RowGroup {
    tvs.list.forEach { tv ->
        row {
            key(tv.id) {
                val used = tv.id == tvs.current?.id
                val how = if (used) state?.words() else null
                val icon = @Composable { IconTile(R.drawable.ic_tv) }
                val bin = @Composable { RowIconButton(R.drawable.ic_delete_outline, stringResource(R.string.tv_remove, tv.name)) { onRemove(tv) } }
                Box(if (used) Modifier.saidWhenChanged() else Modifier) {
                    if (tvs.list.size == 1) ListRow(tv.name, how, leading = icon, trailing = { bin() })
                    else ChoiceRow(tv.name, used, how, leading = icon, beside = bin) { onChoose(tv) }
                }
            }
        }
    }
    row { ListRow(stringResource(R.string.tv_pair_other), onClick = onPair, leading = { IconTile(R.drawable.ic_add) }) }
}

@Composable
private fun RemoteState.words(): String? = when (this) {
    is RemoteState.Ready -> stringResource(if (tv.on) R.string.tv_on else R.string.tv_off)
    RemoteState.Connecting, RemoteState.Resting -> stringResource(R.string.bn_connecting)
    is RemoteState.Failed -> when (why) {
        TvTrouble.AWAY -> stringResource(R.string.tv_no_answer)
        TvTrouble.PAIR_AGAIN -> stringResource(R.string.tv_refused)
        else -> null
    }
}

/** Why the TV in use doesn't obey, with what the person can do about it. */
@Composable
private fun TroubleBanner(trouble: TvTrouble, onAllow: () -> Unit, onAgain: () -> Unit, onPair: () -> Unit) = when (trouble) {
    TvTrouble.PERMISSION, TvTrouble.NO_NETWORK -> BarredBanner(trouble, onAllow)
    TvTrouble.PAIR_AGAIN -> StatusBanner(
        Tone.WARN, Indicator.KEY, stringResource(R.string.tv_pair_again), stringResource(R.string.tv_pair_again_sub), stringResource(R.string.omron_again), onPair, under = true,
    )
    else -> StatusBanner(Tone.WARN, Indicator.LINK_OFF, stringResource(R.string.tv_away), stringResource(R.string.tv_away_sub), stringResource(R.string.band_retry), onAgain, under = true)
}
