package club.touchtech.openmemeband.features

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.database.ContentObserver
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.provider.ContactsContract
import club.touchtech.openmemeband.data.BandLink
import club.touchtech.openmemeband.diagnostics.LogBook
import club.touchtech.openmemeband.protocol.features.BandContact
import club.touchtech.openmemeband.protocol.features.Incoming
import club.touchtech.openmemeband.protocol.features.Phonebook
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Favourite contacts on the band are the phone's starred contacts (up to 10, 21/7), resent when they
 * change. Also answers the band's "whose number is this?" (21/2). Logs counts only, never names or numbers.
 */
class BandContacts(
    private val context: Context,
    private val connection: BandLink,
    private val scope: CoroutineScope,
    private val state: () -> FeatureState,
    /** Whether the band has favourites at all. It can ask whose number calls without them. */
    private val hasFavourites: () -> Boolean = { true },
) {
    private var lastSent: List<BandContact>? = null
    private val shown = ShownOnBands(context, "favourite_contacts")
    private var pending: Job? = null
    private var observing = false
    private var sends = 0
    private var lastCount = 0
    private var lookups = 0

    private val observer = object : ContentObserver(Handler(Looper.getMainLooper())) {
        override fun onChange(selfChange: Boolean) {
            pending?.cancel()
            pending = scope.launch {
                delay(SETTLE_MS)
                if (connection.isReady) sync()
            }
        }
    }

    fun canRead() = context.checkSelfPermission(Manifest.permission.READ_CONTACTS) == PackageManager.PERMISSION_GRANTED

    /** Whether the app could read the contacts when it last looked. */
    private var allowed = false

    fun start() {
        allowed = canRead()
        if (allowed) observe()
    }

    private fun observe() {
        if (observing) return
        runCatching {
            context.contentResolver.registerContentObserver(ContactsContract.Contacts.CONTENT_URI, true, observer)
            observing = true
        }
    }

    fun onReady() {
        lastSent = null
        sync()
    }

    fun onDisconnected() {
        lastSent = null
    }

    fun refresh() {
        lastSent = null
        if (connection.isReady) sync()
    }

    /** Android doesn't say when it lets the app read the contacts, so the app looks each time it is opened. */
    fun onAppOpened() {
        if (canRead() == allowed) return
        allowed = !allowed
        refresh()
    }

    fun onBand(event: Incoming) {
        if (event !is Incoming.ContactLookup) return
        lookups++
        // Always answer: an empty name tells the band the number isn't a contact.
        val name = if (canRead()) runCatching { nameFor(event.number) }.getOrNull() else null
        connection.send(Phonebook.lookupReply(BandContact(context.wristText.name(name.orEmpty()), event.number)), "contact lookup reply")
    }

    /** On, the band's list is the starred contacts. Off, it is left alone if it isn't ours: another app may have set it. */
    private fun sync() {
        if (!hasFavourites()) return
        if (!state().favouritesOn || !canRead()) {
            lastSent = null
            return shown.takeBack(connection, Phonebook.setFavourites(emptyList()), "favourite contacts off")
        }
        observe()
        val contacts = runCatching { starred() }.getOrElse {
            LogBook.w("Reading starred contacts failed", it)
            return
        }
        if (contacts == lastSent) return
        if (connection.send(Phonebook.setFavourites(contacts), "favourite contacts (${contacts.size})")) {
            lastSent = contacts
            shown.shownOn(connection.readyAddress)
            lastCount = contacts.size
            sends++
        }
    }

    /** Starred contacts with a phone number, primary number first, in the phone's display order. */
    private fun starred(): List<BandContact> {
        val out = LinkedHashMap<Long, BandContact>()
        context.contentResolver.query(
            ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
            arrayOf(
                ContactsContract.CommonDataKinds.Phone.CONTACT_ID,
                ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME,
                ContactsContract.CommonDataKinds.Phone.NUMBER,
            ),
            "${ContactsContract.CommonDataKinds.Phone.STARRED} = 1",
            null,
            "${ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME} COLLATE LOCALIZED ASC, " +
                "${ContactsContract.CommonDataKinds.Phone.IS_SUPER_PRIMARY} DESC, ${ContactsContract.CommonDataKinds.Phone.IS_PRIMARY} DESC",
        )?.use { c ->
            while (c.moveToNext()) {
                val id = c.getLong(0)
                val number = c.getString(2)?.takeIf { it.isNotBlank() } ?: continue
                if (id !in out) out[id] = BandContact(context.wristText.name(c.getString(1).orEmpty()).ifBlank { number }, number)
            }
        }
        return out.values.take(Phonebook.MAX_FAVOURITES)
    }

    private fun nameFor(number: String): String? {
        val uri = Uri.withAppendedPath(ContactsContract.PhoneLookup.CONTENT_FILTER_URI, Uri.encode(number))
        return context.contentResolver.query(uri, arrayOf(ContactsContract.PhoneLookup.DISPLAY_NAME), null, null, null)?.use {
            if (it.moveToFirst()) it.getString(0) else null
        }
    }

    /** How many starred contacts have a number, for the settings screen. */
    fun starredCount(): Int = if (canRead()) runCatching { starred().size }.getOrDefault(0) else 0

    fun report(): List<String> = listOf(
        "Favourite contacts on: ${state().favouritesOn}; permission: ${canRead()}; sends since start: $sends, last count: $lastCount; " +
            "band lookups: $lookups",
    )

    private companion object {
        const val SETTLE_MS = 5_000L
    }
}
