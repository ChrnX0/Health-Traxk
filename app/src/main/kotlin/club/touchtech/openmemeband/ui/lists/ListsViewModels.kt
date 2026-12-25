package club.touchtech.openmemeband.ui.lists

import android.app.Application
import android.net.Uri
import android.provider.ContactsContract
import androidx.lifecycle.viewModelScope
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.diagnostics.LogBook
import club.touchtech.openmemeband.features.BandListKeys
import club.touchtech.openmemeband.features.CycleBandStatus
import club.touchtech.openmemeband.features.CycleData
import club.touchtech.openmemeband.features.FeatureHub
import club.touchtech.openmemeband.features.ListEdit
import club.touchtech.openmemeband.features.SosRead
import club.touchtech.openmemeband.protocol.cycle.CycleImport
import club.touchtech.openmemeband.protocol.cycle.CycleSettings
import club.touchtech.openmemeband.protocol.cycle.Period
import club.touchtech.openmemeband.protocol.features.BandContact
import club.touchtech.openmemeband.protocol.features.EmergencySos
import club.touchtech.openmemeband.ui.band.BandMessage
import club.touchtech.openmemeband.ui.band.BandScreenViewModel
import club.touchtech.openmemeband.ui.today.dayName
import java.time.LocalDate
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private fun undo(text: Int, args: List<Any> = emptyList(), onUndo: () -> Unit) =
    BandMessage(text, args, action = R.string.band_undo, long = true, onAction = onUndo)

/** Emergency SOS: the band's switch and up to three contacts. Never logs names or numbers. */
class SosViewModel(application: Application) : BandScreenViewModel(application) {
    val state: StateFlow<SosRead?> = hub.sos.state

    override val refusals = hub.sos.answers.refusals
    override val listKey = BandListKeys.SOS

    fun refresh() = hub.sos.refresh()

    /** SOS needs someone to call. */
    fun needContact() = say(R.string.sos_add_first)

    private fun contacts() = state.value?.setup?.contacts.orEmpty()

    fun setOn(on: Boolean) {
        val setup = state.value?.setup ?: return
        sendAndConfirm(state, if (on) R.string.sos_on_saved else R.string.sos_off_saved, ListEdit.SAVE) {
            hub.sos.save(on, setup.contacts)
        }
    }

    fun add(contact: BandContact) {
        val setup = state.value?.setup ?: return
        val number = EmergencySos.cleanNumber(contact.number)
        if (number.isEmpty()) return say(R.string.sos_no_number)
        val list = contacts()
        if (list.any { EmergencySos.cleanNumber(it.number) == number }) return say(R.string.sos_already)
        if (list.size >= EmergencySos.MAX_CONTACTS) return say(BandMessage(R.string.sos_full, listOf(EmergencySos.MAX_CONTACTS)))
        val added = BandContact(contact.name.trim().ifEmpty { number }, number)
        sendAndConfirm(state, R.string.sos_contact_saved, ListEdit.SAVE) { hub.sos.save(setup.sosOn, list + added) }
    }

    fun remove(contact: BandContact) {
        val setup = state.value?.setup ?: return
        val list = contacts()
        val index = list.indexOf(contact).takeIf { it >= 0 } ?: return
        val rest = list - contact
        // With nobody left to call, SOS goes off too, as it can't be switched on that way.
        val stillOn = setup.sosOn && (rest.isNotEmpty() || setup.callEmergencyServices)
        val removed = if (stillOn == setup.sosOn) R.string.sos_contact_removed else R.string.sos_last_contact_removed
        sendAndConfirm(state, undo(removed) { putBack(contact, index, setup.sosOn) }, ListEdit.DELETE) {
            hub.sos.save(stillOn, rest)
        }
    }

    private fun putBack(contact: BandContact, index: Int, wasOn: Boolean) {
        val setup = state.value?.setup ?: return
        val list = contacts().toMutableList()
        if (list.size >= EmergencySos.MAX_CONTACTS || contact in list) return
        list.add(index.coerceAtMost(list.size), contact)
        sendAndConfirm(state, R.string.sos_contact_saved, ListEdit.SAVE) { hub.sos.save(setup.sosOn || wasOn, list) }
    }

    /** Adds the contact picked in the phone's contacts app ([uri] points at one phone number). */
    fun addPicked(uri: Uri) {
        viewModelScope.launch {
            val picked = withContext(Dispatchers.IO) {
                runCatching {
                    getApplication<Application>().contentResolver.query(
                        uri,
                        arrayOf(ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME, ContactsContract.CommonDataKinds.Phone.NUMBER),
                        null, null, null,
                    )?.use { c -> if (c.moveToFirst()) BandContact(c.getString(0).orEmpty(), c.getString(1).orEmpty()) else null }
                }.onFailure { LogBook.w("Reading the picked contact failed", it) }.getOrNull()
            }
            if (picked == null) say(R.string.sos_no_number) else add(picked)
        }
    }
}

/** Cycle tracking: logging, settings and what's sent to the band. Never logs dates or lengths. */
class CycleViewModel(application: Application) : BandScreenViewModel(application) {
    val data: StateFlow<CycleData> = hub.cycle.data
    val status: StateFlow<CycleBandStatus> = hub.cycle.status

    /** False when the saved profile says male: the log stays on the phone. */
    val sends: StateFlow<Boolean> = hub.state.map(FeatureHub::cycleAllowed)
        .stateIn(viewModelScope, SharingStarted.Eagerly, FeatureHub.cycleAllowed(hub.state.value))

    fun setEnabled(on: Boolean) = hub.cycle.setEnabled(on)

    fun started(date: LocalDate) {
        val latest = data.value.periods.maxByOrNull { it.start }
        if (latest == null || date.isAfter(latest.end ?: latest.start)) return hub.cycle.periodStarted(date)
        // One from before the newest is over already, so it comes with an end.
        val past = CycleImport.forgotten(data.value.periods, date, data.value.settings.periodDays) ?: return say(R.string.cycle_overlaps)
        hub.cycle.importPeriods(listOf(past))
        say(BandMessage(R.string.cycle_past_added, listOf(getApplication<Application>().resources.dayName(past.end!!, inside = true, LocalDate.now(), Locale.getDefault()))))
    }

    fun ended(date: LocalDate) = hub.cycle.periodEnded(date)

    fun delete(p: Period) {
        hub.cycle.deletePeriod(p)
        say(undo(R.string.cycle_period_deleted) { hub.cycle.restorePeriod(p) })
    }

    /** [found] is null when Health Connect couldn't be read. */
    fun import(found: List<Period>?) {
        if (found == null) return say(R.string.traxk_cycle_import_failed)
        val added = hub.cycle.importPeriods(found)
        say(if (added > 0) R.string.traxk_cycle_import_done else R.string.traxk_cycle_import_none)
    }

    fun settings(change: (CycleSettings) -> CycleSettings) = hub.cycle.setSettings(change(data.value.settings))

    fun setBandReminders(on: Boolean) = hub.cycle.setBandReminders(on)

    fun clearAll() {
        hub.cycle.clearAll()
        say(R.string.cycle_cleared)
    }
}
