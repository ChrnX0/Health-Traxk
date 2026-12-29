package club.touchtech.openmemeband.data

import android.app.NotificationChannel
import android.service.notification.NotificationListenerService.Ranking
import android.service.notification.NotificationListenerService.RankingMap
import org.robolectric.util.ReflectionHelpers
import org.robolectric.util.ReflectionHelpers.ClassParameter

/** What Android tells of the notice with this [key] beside the notice itself: how much its channel may disturb, by [importance] and by what the person changed in it. */
fun ranking(importance: Int, key: String? = null, change: NotificationChannel.() -> Unit = {}): Ranking = Ranking().apply {
    ReflectionHelpers.setField(this, "mKey", key)
    ReflectionHelpers.setField(this, "mImportance", importance)
    ReflectionHelpers.setField(this, "mChannel", NotificationChannel("c", "c", importance).apply(change))
}

/** The form in which it comes with each notice. */
fun rankingMap(vararg rankings: Ranking): RankingMap =
    ReflectionHelpers.callConstructor(RankingMap::class.java, ClassParameter.from(Array<Ranking>::class.java, rankings))
