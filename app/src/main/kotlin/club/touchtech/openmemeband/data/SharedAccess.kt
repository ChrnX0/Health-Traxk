package club.touchtech.openmemeband.data

import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import android.util.Base64
import club.touchtech.openmemeband.health.JsonFile
import club.touchtech.openmemeband.health.longOrNull
import club.touchtech.openmemeband.health.objects
import club.touchtech.openmemeband.protocol.data.AccessGrant
import club.touchtech.openmemeband.protocol.data.AccessGrants
import java.security.SecureRandom
import java.util.UUID
import kotlinx.coroutines.flow.StateFlow
import org.json.JSONArray
import org.json.JSONObject

/**
 * Which apps on this phone may read some of the data, until when, and every read they tried (051, 086).
 * `files/shared_access.json`: keys only make sense on this phone, so it's not in backups.
 */
internal object SharedAccess {
    private const val MAX_READS = 300
    private const val DAY_S = 86_400L

    /** Refusals from the same app count once in this long, so it can't push the rest off the list. */
    private const val REPEAT_S = 600L
    private val file = JsonFile("shared_access.json")
    val changes: StateFlow<Long> = file.changes

    fun grants(context: Context): List<AccessGrant> = file.read(context).objects("grants") { o ->
        val scopes = o.getJSONArray("scopes")
        AccessGrant(
            id = o.getString("id"),
            label = o.getString("label"),
            keyHash = o.getString("key"),
            scopes = (0 until scopes.length()).mapTo(LinkedHashSet()) { AccessGrant.Scope.valueOf(scopes.getString(it)) },
            createdAt = o.getLong("created"),
            until = o.getLong("until"),
            oldest = o.getLong("oldest"),
            revokedAt = o.longOrNull("revoked"),
        )
    }.sortedByDescending { it.createdAt }

    fun reads(context: Context): List<AccessGrants.Read> = readsOf(file.read(context))

    private fun readsOf(root: JSONObject) = root.objects("reads") { o ->
        AccessGrants.Read(
            at = o.getLong("at"),
            grant = o.optString("grant").ifEmpty { null },
            app = o.getString("app"),
            scope = o.optString("scope").ifEmpty { null }?.let(AccessGrant.Scope::valueOf),
            outcome = AccessGrants.Outcome.valueOf(o.getString("outcome")),
            rows = o.optInt("rows"),
        )
    }

    /** Makes a grant and returns its key, which is shown this once and never stored. */
    @Synchronized
    fun create(context: Context, label: String, scopes: Set<AccessGrant.Scope>, validDays: Int, pastDays: Int): String {
        val key = Base64.encodeToString(ByteArray(24).also { SecureRandom().nextBytes(it) }, Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)
        val now = System.currentTimeMillis() / 1000
        val grant = JSONObject()
            .put("id", UUID.randomUUID().toString())
            .put("label", label)
            .put("key", AccessGrants.hash(key))
            .put("scopes", JSONArray(scopes.map { it.name }))
            .put("created", now)
            .put("until", now + validDays * DAY_S)
            .put("oldest", now - pastDays * DAY_S)
        file.edit(context) { root -> root.put("grants", (root.optJSONArray("grants") ?: JSONArray()).put(grant)) }
        refresh(context)
        return key
    }

    @Synchronized
    fun revoke(context: Context, id: String) {
        file.edit(context) { root ->
            val all = root.optJSONArray("grants") ?: return@edit
            for (i in 0 until all.length()) {
                val o = all.optJSONObject(i) ?: continue
                if (o.optString("id") == id && !o.has("revoked")) o.put("revoked", System.currentTimeMillis() / 1000)
            }
        }
        refresh(context)
    }

    /** Takes a grant that no longer works, and its reads, off the list. */
    @Synchronized
    fun forget(context: Context, id: String) {
        val now = System.currentTimeMillis() / 1000
        if (grants(context).none { it.id == id && it.state(now) != AccessGrant.State.ACTIVE }) return
        file.edit(context) { root ->
            for ((list, key) in listOf("grants" to "id", "reads" to "grant")) {
                val all = root.optJSONArray(list) ?: continue
                root.put(list, JSONArray((0 until all.length()).mapNotNull { all.optJSONObject(it) }.filter { it.optString(key) != id }))
            }
        }
    }

    @Synchronized
    fun note(context: Context, read: AccessGrants.Read) {
        val log = reads(context)
        val repeated = read.outcome != AccessGrants.Outcome.ALLOWED &&
            log.any { it.app == read.app && it.grant == read.grant && it.outcome == read.outcome && read.at - it.at in 0 until REPEAT_S }
        if (!repeated) write(context, (log + read).sortedByDescending { it.at }.take(MAX_READS))
    }

    /** [oldest] in Unix ms, as the other logs' retention. */
    @Synchronized
    fun prune(context: Context, oldest: Long) {
        val log = reads(context)
        val kept = log.filter { it.at * 1000 >= oldest }
        if (kept.size < log.size) write(context, kept)
    }

    private fun write(context: Context, log: List<AccessGrants.Read>) = file.edit(context) { root ->
        root.put(
            "reads",
            JSONArray(
                log.map {
                    JSONObject().put("at", it.at).put("grant", it.grant.orEmpty()).put("app", it.app)
                        .put("scope", it.scope?.name.orEmpty()).put("outcome", it.outcome.name).put("rows", it.rows)
                },
            ),
        )
    }

    /** The provider only exists for other apps while some grant is good. */
    fun refresh(context: Context) {
        val now = System.currentTimeMillis() / 1000
        val on = grants(context).any { it.state(now) == AccessGrant.State.ACTIVE }
        context.packageManager.setComponentEnabledSetting(
            ComponentName(context, SharedDataProvider::class.java),
            if (on) PackageManager.COMPONENT_ENABLED_STATE_ENABLED else PackageManager.COMPONENT_ENABLED_STATE_DISABLED,
            PackageManager.DONT_KILL_APP,
        )
    }

    fun authority(context: Context) = "${context.packageName}.shared"
}
