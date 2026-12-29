package club.touchtech.openmemeband.update

import org.json.JSONArray
import org.json.JSONObject

/** A version newer than the one installed. [changes] is what it has that the installed one lacks, the newest first. */
data class UpdateInfo(val versionCode: Long, val url: String, val sha256: String, val size: Long, val changes: List<String>) {
    init {
        require(url.startsWith(Releases.AT) && ".." !in url) { "Not one of our releases: $url" }
        require(SUM.matches(sha256)) { "Not a SHA-256: $sha256" }
        require(size in 1..LARGEST) { "Not the size of the app: $size" }
    }

    internal fun toJson(): JSONObject =
        JSONObject().put("versionCode", versionCode).put("url", url).put("sha256", sha256).put("size", size).put("changes", JSONArray(changes))

    internal companion object {
        private val SUM = Regex("[0-9a-f]{64}")
        private const val LARGEST = 200L * 1024 * 1024

        fun of(json: JSONObject) = of(json, json.getJSONArray("changes").let { all -> List(all.length(), all::getString) })

        fun of(json: JSONObject, changes: List<String>) =
            UpdateInfo(json.getLong("versionCode"), json.getString("url"), json.getString("sha256"), json.getLong("size"), changes)
    }
}

private const val LONGEST_TEXT = 200

/**
 * What the newest version offers to the installed one, of this [code] and [name]: [text] is the update.json of our releases, which
 * tools/ci/update_info.py writes. Null when there is none newer, or when all that came since changes nothing in the app.
 */
internal fun newerVersion(text: String, code: Long, name: String): UpdateInfo? {
    val told = JSONObject(text)
    if (told.getLong("versionCode") <= code) return null
    val all = told.getJSONArray("commits").let { list -> List(list.length(), list::getJSONObject) }
    // The version is named after the commit it was built from: "build.100283+8ff79c6-debug".
    val own = name.substringAfter('+', "").take(7)
    val since = all.takeWhile { it.getString("id") != own }
    val changes = since.map { it.optString("text").take(LONGEST_TEXT) }.filter { it.isNotBlank() }.distinct()
    return if (changes.isEmpty() && since.size < all.size) null else UpdateInfo.of(told, changes)
}
