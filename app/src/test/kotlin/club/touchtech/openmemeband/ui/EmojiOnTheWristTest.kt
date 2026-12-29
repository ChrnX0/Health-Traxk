package club.touchtech.openmemeband.ui

import android.Manifest
import android.app.Notification
import android.app.Person
import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import android.os.Process
import android.service.notification.StatusBarNotification
import club.touchtech.openmemeband.bandManager
import club.touchtech.openmemeband.data.PhoneCalendar
import club.touchtech.openmemeband.data.PhoneContacts
import club.touchtech.openmemeband.data.SimulatedBand
import club.touchtech.openmemeband.data.ShadowPhoneCalls
import club.touchtech.openmemeband.features
import club.touchtech.openmemeband.features.FeatureState
import club.touchtech.openmemeband.ui.nav.Route
import java.time.LocalDate
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.robolectric.Shadows.shadowOf

/** Emojis in what the phone sends to the wrist: the band's own drawing, a letter that looks like it, or its name. Never an empty rectangle. */
class EmojiOnTheWristTest : RealUse() {
    private val contacts by lazy { PhoneContacts.setUp() }

    @After
    fun nobodyCalls() = ShadowPhoneCalls.quiet()

    private fun together(change: (FeatureState) -> FeatureState = { it }) {
        useAtRest()
        app.features.update { change(it.copy(notificationsOn = true, allowedApps = setOf(CHAT))) }
        assertTrue(await { app.features.state.value.notificationsOn })
    }

    @Suppress("DEPRECATION") // the only public constructor
    private fun arrives(notice: Notification, id: Int = 1) = app.features.notifications.onPosted(
        StatusBarNotification(CHAT, CHAT, id, null, 1000, 0, 0, notice, Process.myUserHandle(), System.currentTimeMillis()),
    )

    private fun notice(title: String, text: String, category: String? = null): Notification =
        Notification.Builder(app, "c").setContentTitle(title).setContentText(text).setCategory(category).build()

    private fun inGroup(group: String, from: String, text: String): Notification = Notification.Builder(app, "c").setStyle(
        Notification.MessagingStyle(Person.Builder().setName("Eu").build()).setGroupConversation(true).setConversationTitle(group)
            .addMessage(text, System.currentTimeMillis(), Person.Builder().setName(from).build()),
    ).build()

    /** Title and text of the only message on the wrist. */
    private fun assertWrist(title: String, text: String) {
        await { band.notices.isNotEmpty() }
        assertEquals("the app says ${app.bandManager.log.value.takeLast(9)}", listOf(title to text), band.notices.values.map { it.title to it.body })
    }

    @Test
    fun `a message`() {
        together()
        arrives(notice("Mãe ❤️🌻", "Parabéns!🎂🎈 👏🏽"))
        assertWrist("Mãe \uA001", "Parabéns! [bolo, balão] \uA035")
    }

    @Test
    fun `an app named with an emoji`() {
        val own = ApplicationInfo().apply { packageName = CHAT; nonLocalizedLabel = "Papo 💬" }
        shadowOf(app.packageManager).installPackage(PackageInfo().apply { packageName = CHAT; applicationInfo = own })
        together()
        arrives(notice("Mãe", "Oi"))
        assertWrist("Mãe", "Oi")
        assertEquals("Papo", band.notices.values.single().appName)
    }

    @Test
    fun `in a group who wrote is a name too`() {
        together()
        arrives(inGroup("Família 🏠", from = "Ana 🦋", text = "cheguei 🏠"))
        assertWrist("Família", "Ana: cheguei [casa]")
    }

    @Test
    fun `the name of an event can be its emoji`() {
        together()
        arrives(notice("🎂 Ana", "Amanhã", Notification.CATEGORY_EVENT))
        assertWrist("[bolo] Ana", "Amanhã")
    }

    @Test
    fun `a daily question`() {
        together()
        app.features.notifications.ask("remedy", LocalDate.now().toEpochDay(), "Tomou o remédio? 💊", "Bom dia ☀️")
        assertWrist("Tomou o remédio?", "Bom dia \uA050")
    }

    @Test
    fun `whose call it is`() {
        shadowOf(app).grantPermissions(Manifest.permission.READ_PHONE_STATE, Manifest.permission.READ_CALL_LOG, Manifest.permission.READ_CONTACTS)
        contacts.starred += "Mãe ❤️🌻" to NUMBER
        together { it.copy(callsOn = true) }
        ShadowPhoneCalls.ring(NUMBER)
        await { band.caller == NUMBER }
        assertEquals("Mãe ♥", band.notices.values.single { it.call }.title)
    }

    @Test
    fun `whose number it is, when the band asks`() {
        shadowOf(app).grantPermissions(Manifest.permission.READ_CONTACTS)
        contacts.starred += "Mãe ❤️🌻" to NUMBER
        together()
        band.asksWhose(NUMBER)
        await { band.namedAs != null }
        assertEquals("Mãe ♥" to NUMBER, band.namedAs)
    }

    /** Letters only: whether the band draws its emojis on the pages that show these was never seen. */
    @Test
    fun `events and favourite contacts`() {
        shadowOf(app).grantPermissions(Manifest.permission.READ_CALENDAR, Manifest.permission.READ_CONTACTS)
        val soon = System.currentTimeMillis() / 1000 + 7_200
        PhoneCalendar.setUp().events += listOf(PhoneCalendar.Event("🎂 Ana", soon, place = "Casa 🏠"), PhoneCalendar.Event("❤️ Bia", soon + 7_200))
        contacts.starred += listOf("Mãe ❤️🌻" to NUMBER, "🏻" to ANOTHER)
        band.model = SimulatedBand.ANOTHER // a Band 10 has no favourite contacts
        together { it.copy(calendarOn = true, favouritesOn = true) }
        await { band.fromPhone.events.isNotEmpty() && band.fromPhone.favourites.isNotEmpty() }
        assertEquals(listOf("[bolo] Ana" to "Casa [casa]", "♥ Bia" to ""), band.fromPhone.events.map { it.title to it.place })
        assertEquals("one whose name comes out empty goes by the number", listOf("Mãe ♥" to NUMBER, ANOTHER to ANOTHER), band.fromPhone.favourites)
    }

    @Test
    fun `the names can be left out`() {
        shadowOf(app).grantPermissions(Manifest.permission.READ_CALENDAR)
        PhoneCalendar.setUp().events += PhoneCalendar.Event("🎂 Ana", System.currentTimeMillis() / 1000 + 7_200)
        together { it.copy(calendarOn = true) }
        fun events() = band.fromPhone.events.map { it.title }
        await { events() == listOf("[bolo] Ana") }
        go(Route.Alerts)
        assertSees("A pulseira só tem o desenho de 100 emojis. Os outros vão como [bolo].")
        tap("Emojis pelo nome")
        assertSees("A pulseira só tem o desenho de 100 emojis. Os outros ficam de fora.")
        await { events() == listOf("Ana") }
        assertEquals("in the calendar", listOf("Ana"), events())
        arrives(notice("Mãe", "Parabéns!🎂 ❤️"))
        assertWrist("Mãe", "Parabéns! \uA001")
        arrives(notice("🎂 Bia", "Amanhã", Notification.CATEGORY_EVENT), id = 2)
        await { band.notices.size == 2 }
        assertEquals("and in the notice of an event", setOf("Mãe", "Bia"), band.notices.values.map { it.title }.toSet())
    }

    private companion object {
        const val CHAT = "chat.app"
        const val NUMBER = "+5511911111111"
        const val ANOTHER = "+5511922222222"
    }
}
