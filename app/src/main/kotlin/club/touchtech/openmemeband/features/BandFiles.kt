package club.touchtech.openmemeband.features

import android.content.Context
import android.net.Uri
import android.os.SystemClock
import androidx.annotation.StringRes
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.data.BandConnection
import club.touchtech.openmemeband.data.whyNotSent
import club.touchtech.openmemeband.diagnostics.LogBook
import club.touchtech.openmemeband.protocol.features.AppFile
import club.touchtech.openmemeband.protocol.features.BandApp
import club.touchtech.openmemeband.protocol.features.BandFilesFormat
import club.touchtech.openmemeband.protocol.features.BandList
import club.touchtech.openmemeband.protocol.features.DataUpload
import club.touchtech.openmemeband.protocol.features.FaceFile
import club.touchtech.openmemeband.protocol.features.FaceStyle
import club.touchtech.openmemeband.protocol.features.FaceStyles
import club.touchtech.openmemeband.protocol.features.Incoming
import club.touchtech.openmemeband.protocol.features.QuickApps
import club.touchtech.openmemeband.protocol.features.UploadAck
import club.touchtech.openmemeband.protocol.features.WatchFace
import club.touchtech.openmemeband.protocol.features.Watchfaces
import java.io.IOException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.mapNotNull
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/** Where an install or other face/app action stands, for the card. */
sealed interface FileJob {
    data object Idle : FileJob

    /**
     * [install] is false for a switch or a removal, whose card says only what is being done. [style] is the one that a face is being
     * given, for the page to show on it: that takes no card.
     */
    data class Working(val step: String, val progress: Float? = null, val install: Boolean = true, val style: String? = null) : FileJob
    data class Done(val message: String, override val install: Boolean = true, override val at: Long = SystemClock.elapsedRealtime()) : FileJob, Finished
    data class Failed(val message: String, override val install: Boolean = true, override val at: Long = SystemClock.elapsedRealtime()) : FileJob, Finished

    /** A result; [at] is when it came in (elapsed realtime), so its card's timer runs from then, not from when it's shown. */
    sealed interface Finished {
        val at: Long
        val install: Boolean
    }
}

/**
 * Watch faces and quick apps on the band: list, switch, delete, and install from a file the user
 * picks (docs/protocol/spec-watchfaces-apps.md §5). One job at a time. The file format is
 * unconfirmed on the Band 10, so each face file's header goes to the log.
 */
class BandFiles(
    private val context: Context,
    private val connection: BandConnection,
    private val scope: CoroutineScope,
    /** The band showed the style that it was asked for. */
    private val styleProved: () -> Unit,
    private val iconUploadBusy: () -> Boolean,
) {
    private val _faces = MutableStateFlow<List<WatchFace>?>(null)
    val faces: StateFlow<List<WatchFace>?> = _faces.asStateFlow()

    private val _apps = MutableStateFlow<List<BandApp>?>(null)
    val apps: StateFlow<List<BandApp>?> = _apps.asStateFlow()

    private val _job = MutableStateFlow<FileJob>(FileJob.Idle)
    val job: StateFlow<FileJob> = _job.asStateFlow()

    val faceAnswers = ListAnswers()
    val appAnswers = ListAnswers()

    /** Face previews and app icons taken from files installed through this app. */
    val previews = FacePreviews(context, scope)

    private val replies = MutableSharedFlow<Incoming>(extraBufferCapacity = 32)
    private var running: Job? = null

    @Volatile private var bandCancelled = false

    /** True between our 22/0 request and the band's answer, so the answer comes here and not to the icons. */
    @Volatile var awaitingUploadAnswer = false
        private set

    /** A face or app upload is under way; icon uploads wait. */
    val busy: Boolean get() = running?.isActive == true

    /** Ends a job with [text], which the user reads in the app's language. */
    internal class Stop(val text: String) : Exception(text)

    private fun text(@StringRes id: Int, vararg args: Any): String = context.getString(id, *args)

    fun refresh() {
        faceAnswers.asked()
        appAnswers.asked()
        connection.send(Watchfaces.listRequest(), "watch face list request")
        connection.send(QuickApps.listRequest(), "band app list request")
    }

    /**
     * Asks once more for both: the band says nothing when another face is put on, on the wrist. Not in the middle of a
     * job, which waits for a list of its own.
     */
    fun readAgain() {
        if (busy) return
        if (faceAnswers.worthAsking) {
            faceAnswers.asked(routine = true)
            connection.send(Watchfaces.listRequest(), "watch face list request", quiet = true)
        }
        if (appAnswers.worthAsking) {
            appAnswers.asked(routine = true)
            connection.send(QuickApps.listRequest(), "band app list request", quiet = true)
        }
    }

    fun onDisconnected() {
        _faces.value = null
        _apps.value = null
        faceAnswers.onDisconnected()
        appAnswers.onDisconnected()
    }

    fun onBand(event: Incoming) {
        when (event) {
            is Incoming.FaceList -> {
                faceAnswers.given()
                if (!faceAnswers.routine || event.faces != _faces.value) LogBook.i("Band has ${event.faces.size} watch faces (${event.faces.count { it.canRemove }} removable)")
                _faces.value = event.faces
            }
            is Incoming.AppList -> {
                appAnswers.given()
                val apps = event.apps.sortedBy { it.name.lowercase() }
                if (!appAnswers.routine || apps != _apps.value) LogBook.i("Band has ${apps.size} apps (${apps.count { it.canRemove }} removable)")
                _apps.value = apps
            }
            is Incoming.ListRefused -> when (event.list) {
                BandList.FACES -> faceAnswers.readRefused()
                BandList.APPS -> appAnswers.readRefused()
                else -> Unit
            }
            is Incoming.UploadAnswer -> awaitingUploadAnswer = false
            Incoming.UploadCancelled -> {
                bandCancelled = true
                LogBook.w("Band cancelled the upload")
            }
            else -> Unit
        }
        replies.tryEmit(event)
    }

    fun setCurrentFace(face: WatchFace) = job(text(R.string.traxk_file_switching), install = false) {
        val ok = request(Watchfaces.setCurrent(face.id), "set watch face", SHORT_MS) { (it as? Incoming.FaceAnswer)?.takeIf { a -> a.subtype == Watchfaces.SUB_SET } }
        refreshFaces()
        if (ok?.ok != true) throw Stop(text(if (ok == null) R.string.traxk_file_no_answer else R.string.traxk_file_no_switch))
        text(R.string.traxk_file_face_set)
    }

    /**
     * Puts [face] on the wrist with [style]. The band says yes also to a style that it doesn't have, and then shows its first one, so only what
     * it tells of the face afterwards counts. What else was chosen on the wrist goes along as it is now, not as the page has it.
     */
    fun setStyle(face: WatchFace, style: FaceStyle) = job(FileJob.Working(text(R.string.traxk_file_styling), install = false, style = style.name)) {
        val before = (refreshFaces() ?: throw Stop(text(R.string.traxk_file_no_answer))).firstOrNull { it.id == face.id } ?: throw Stop(text(R.string.traxk_file_no_style))
        val answer = request(Watchfaces.setStyle(before, style), "set face style", SHORT_MS) { it as? Incoming.FaceEdited }
        val now = refreshFaces()?.firstOrNull { it.id == face.id }?.look?.style
        LogBook.i("Face style: the band answered ${answer?.code ?: "nothing"}, and ${if (now == style.name) "has it" else "has another"}")
        if (now != style.name) throw Stop(text(if (answer == null) R.string.traxk_file_no_answer else R.string.traxk_file_no_style))
        if (before.look.style != now) styleProved()
        null
    }

    fun deleteFace(face: WatchFace) = job(text(R.string.traxk_file_deleting), install = false) {
        if (!face.canRemove || face.current) throw Stop(text(R.string.traxk_file_face_locked))
        val ok = request(Watchfaces.delete(face.id), "delete watch face", SHORT_MS) { (it as? Incoming.FaceAnswer)?.takeIf { a -> a.subtype == Watchfaces.SUB_DELETE } }
        refreshFaces()
        if (ok?.ok != true) throw Stop(text(if (ok == null) R.string.traxk_file_no_answer else R.string.traxk_file_no_delete))
        previews.deleteFace(face.id)
        text(R.string.traxk_file_face_deleted)
    }

    fun uninstallApp(app: BandApp) = job(text(R.string.traxk_file_removing), install = false) {
        if (!app.canRemove) throw Stop(text(R.string.traxk_file_app_locked))
        // The band often doesn't answer; give it a moment, then check the list.
        request(QuickApps.uninstall(app), "uninstall band app", 3_000) { it as? Incoming.AppChanged }
        val apps = refreshApps()
        if (apps?.any { it.packageName == app.packageName } == true) throw Stop(text(R.string.traxk_file_app_still))
        text(R.string.traxk_file_app_removed)
    }

    fun installFace(uri: Uri) = job(text(R.string.traxk_file_reading)) {
        var data = read(uri)
        val file = BandFilesFormat.face(data)
        LogBook.i("Face file: ${data.size} bytes, format ${file?.format ?: "unknown"}, has id ${file?.id != null}, header ${BandFilesFormat.header(data)}")
        if (file == null) throw Stop(text(R.string.traxk_file_not_face))
        var id = file.id ?: throw Stop(text(R.string.traxk_file_no_face_id))
        if (BandFilesFormat.isPlaceholderId(id)) {
            // An all-zero ID would clash with any other face that has one; give this copy its own.
            id = BandFilesFormat.randomId(id.length)
            data = BandFilesFormat.withId(data, id)
            LogBook.i("Face file had a placeholder ID; gave it a new ${id.length}-digit one")
        }

        install(id, file, data) {
            request(Watchfaces.setCurrent(id), "set watch face", SHORT_MS) { it as? Incoming.FaceAnswer }
            refreshFaces()
            withContext(Dispatchers.IO) { previews.saveFace(id, data) }
            text(R.string.traxk_file_face_already)
        }
    }

    /**
     * Puts on the wrist a face that the app makes itself, always under the same [id], in the place of the one that it made before. [make] gives the file, after
     * whatever has to come first, and says what it is doing. [former] gets the face that was on the wrist until then, if that wasn't one of these.
     */
    internal fun installMade(id: String, former: (String) -> Unit, make: suspend (step: (Int) -> Unit) -> ByteArray) = job(text(R.string.photo_face_making)) {
        val made = make { step -> _job.value = FileJob.Working(text(step)) }
        _job.value = FileJob.Working(text(R.string.traxk_file_asking))
        val there = refreshFaces() ?: throw Stop(text(R.string.traxk_file_no_answer))
        // The band only takes a newer one in the place of what it has, and the phone's clock, which tells the new from the old, may have been set back.
        val old = there.firstOrNull { it.id == id }?.version ?: 0
        val data = if (BandFilesFormat.face(made)!!.version > old) made else BandFilesFormat.withVersion(made, old + 1)
        val file = BandFilesFormat.face(data)!!
        LogBook.i("Face made here: ${data.size} bytes, version ${file.version}, the band has version $old")
        val done = install(id, file, data) { throw Stop(text(R.string.photo_face_not_replaced, file.name.orEmpty())) }
        there.firstOrNull { it.current && it.id != id }?.let { former(it.id) }
        done
    }

    /**
     * Has the band show [face] again, one that came with it and that it hides, called [name] here. [make] gives another face with the same id and version, after
     * whatever has to come first, and says what it is doing: of a file like that the band only looks at whose it is, and then puts its own back on the wrist
     * (docs/protocol/spec-watchfaces-apps.md §1.4). A band that has its own in some other version keeps the file instead, and so the list is read again.
     */
    internal fun bringBack(face: WatchFace, name: String, proved: () -> Unit, make: suspend (step: (Int) -> Unit) -> ByteArray) = job(text(R.string.photo_face_making)) {
        val data = make { step -> _job.value = FileJob.Working(text(step)) }
        _job.value = FileJob.Working(text(R.string.traxk_file_asking))
        val before = refreshFaces() ?: throw Stop(text(R.string.traxk_file_no_answer))
        if (before.none { it.id == face.id }) {
            put(face.id, BandFilesFormat.face(data)!!, data)
            val now = refreshFaces() ?: throw Stop(text(R.string.traxk_file_no_answer))
            val back = now.firstOrNull { it.id == face.id } ?: throw Stop(text(R.string.traxk_file_face_not_kept))
            LogBook.i("A face of the band's own was asked back: ${if (FaceStyles.isOriginal(back)) "it is there" else "the band kept the file instead"}")
            if (!FaceStyles.isOriginal(back)) throw Stop(text(if (takeOut(back, before.firstOrNull { it.current })) R.string.own_face_other else R.string.own_face_plain_stays))
            proved()
        }
        text(R.string.own_face_back, name)
    }

    /** Deletes [face], which is on the wrist, and puts [other] on. Whether it is gone. */
    private suspend fun takeOut(face: WatchFace, other: WatchFace?): Boolean {
        if (other != null) request(Watchfaces.setCurrent(other.id), "set watch face", SHORT_MS) { (it as? Incoming.FaceAnswer)?.takeIf { a -> a.subtype == Watchfaces.SUB_SET } }
        request(Watchfaces.delete(face.id), "delete watch face", SHORT_MS) { (it as? Incoming.FaceAnswer)?.takeIf { a -> a.subtype == Watchfaces.SUB_DELETE } }
        return refreshFaces()?.none { it.id == face.id } == true
    }

    /** Installs the face in [data], or does what [already] says when the band has this version or a newer one. Gives what to tell the person. */
    private suspend fun install(id: String, file: FaceFile, data: ByteArray, already: suspend () -> String): String {
        if (!put(id, file, data)) return already()
        val faces = refreshFaces()
        if (faces != null && faces.none { it.id == id }) throw Stop(text(R.string.traxk_file_face_not_kept))
        withContext(Dispatchers.IO) { previews.saveFace(id, data) }
        return text(R.string.traxk_file_face_installed, file.name ?: id)
    }

    /** Sends the face in [data], which the band then puts on the wrist. False, with nothing sent, when it has this version or a newer one. */
    private suspend fun put(id: String, file: FaceFile, data: ByteArray): Boolean {
        _job.value = FileJob.Working(text(R.string.traxk_file_asking))
        val prep = request(Watchfaces.prepare(id, data.size, file.version), "watch face install request", SHORT_MS) { it as? Incoming.FacePrepared }
            ?: throw Stop(text(R.string.traxk_file_no_answer))
        LogBook.i("Band answered the face install request: status ${prep.status}, can replace ${prep.canReplace}")
        if (Watchfaces.alreadyThere(prep.status)) return false
        if (prep.status != Watchfaces.OK) throw Stop(faceStatusText(prep.status, prep.canReplace))

        val result = replies.firstDuring(RESULT_MS, { it as? Incoming.FaceInstalled }) {
            upload(DataUpload.TYPE_WATCHFACE, data, "watch face")
            _job.value = FileJob.Working(text(R.string.traxk_file_installing), 0.99f)
        }
        LogBook.i("Face install result: ${result?.let { "code ${it.code}, same id ${it.id == id}" } ?: "none within ${RESULT_MS / 1000} s"}")
        if (result != null && result.code !in 2..3) throw Stop(faceStatusText(result.code, false))
        if (result?.code != 3) request(Watchfaces.setCurrent(id), "set watch face", SHORT_MS) { it as? Incoming.FaceAnswer }
        return true
    }

    fun installApp(uri: Uri) = job(text(R.string.traxk_file_reading)) {
        val data = read(uri)
        val app = BandFilesFormat.app(data) ?: throw Stop(text(R.string.traxk_file_not_app))
        LogBook.i("App file: ${data.size} bytes, version code ${app.versionCode}")

        _job.value = FileJob.Working(text(R.string.traxk_file_asking))
        val was = refreshApps()?.firstOrNull { it.packageName == app.packageName }?.versionCode
        val prep = request(QuickApps.prepare(app.packageName, app.versionCode, data.size), "band app install request", SHORT_MS) { it as? Incoming.AppPrepared }
            ?: throw Stop(text(R.string.traxk_file_no_answer))
        LogBook.i("Band answered the app install request: status ${prep.status}")
        if (prep.status != 0) throw Stop(text(R.string.traxk_file_app_refused, prep.status))

        val told = send(app, data, was)
        LogBook.i("App install result: ${told ?: "none within ${RESULT_MS / 1000} s"}")
        val apps = refreshApps()
        if (apps == null && told == null) throw Stop(text(R.string.traxk_file_no_answer))
        if (apps?.have(app, was) == false) throw Stop(text(R.string.traxk_file_app_not_kept))
        withContext(Dispatchers.IO) { previews.saveAppIcon(app.packageName, data) }
        text(R.string.traxk_file_app_installed, app.name)
    }

    /** Whether the band has [app] by now, and not still the version that it had before, [was]. One that lists no versions is taken at its word. */
    private fun List<BandApp>.have(app: AppFile, was: Int?) =
        any { it.packageName == app.packageName && (it.versionCode == null || it.versionCode == app.versionCode || it.versionCode != was) }

    /**
     * Sends [app], which is in [data], and waits for the band to have it. How that was told, or null when it wasn't. Nobody has seen a band say
     * that it is done with an app, so its list is asked for meanwhile. [was] is the version that it had before.
     */
    private suspend fun send(app: AppFile, data: ByteArray, was: Int?): String? = coroutineScope {
        var asking: Job? = null
        replies.firstDuring(
            RESULT_MS,
            {
                when {
                    it is Incoming.AppChanged && it.subtype != QuickApps.SUB_UNINSTALL -> "installed notice"
                    it is Incoming.AppList && it.apps.have(app, was) -> "in the band's list"
                    else -> null
                }
            },
        ) {
            upload(DataUpload.TYPE_APP, data, "band app")
            _job.value = FileJob.Working(text(R.string.traxk_file_installing), 0.99f)
            asking = launch {
                while (true) {
                    delay(LOOK_MS)
                    connection.send(QuickApps.listRequest(), "band app list request", quiet = true)
                }
            }
        }.also { asking?.cancel() }
    }

    fun clearResult() {
        if (_job.value is FileJob.Done || _job.value is FileJob.Failed) _job.value = FileJob.Idle
    }

    private fun job(first: String, install: Boolean = true, block: suspend () -> String?) = job(FileJob.Working(first, install = install), block)

    /** [block] gives what to tell the person at the end, or null when the page already shows it. */
    private fun job(first: FileJob.Working, block: suspend () -> String?) {
        if (busy) return
        val install = first.install
        if (!connection.isReady) {
            _job.value = FileJob.Failed(text(connection.state.value.whyNotSent), install)
            return
        }
        _job.value = first
        running = scope.launch {
            _job.value = try {
                block()?.let { FileJob.Done(it, install) } ?: FileJob.Idle
            } catch (e: Stop) {
                FileJob.Failed(e.text, install)
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                LogBook.w("Face/app job failed", e)
                FileJob.Failed(text(R.string.traxk_file_failed), install)
            } finally {
                awaitingUploadAnswer = false
            }
            (_job.value as? FileJob.Failed)?.let { LogBook.w("Face/app job: ${it.message}") }
        }
    }

    private suspend fun read(uri: Uri): ByteArray = withContext(Dispatchers.IO) {
        try {
            context.contentResolver.openInputStream(uri)?.use { input ->
                val out = java.io.ByteArrayOutputStream()
                val buf = ByteArray(1 shl 16)
                while (true) {
                    val n = input.read(buf)
                    if (n < 0) break
                    out.write(buf, 0, n)
                    if (out.size() > BandFilesFormat.MAX_BYTES) throw Stop(text(R.string.traxk_file_too_big))
                }
                out.toByteArray()
            }
        } catch (e: IOException) {
            // One in the cloud with no internet, or erased meanwhile.
            LogBook.w("Face/app file can't be read (${e.javaClass.simpleName})")
            null
        } ?: throw Stop(text(R.string.traxk_file_cant_open))
    }.also { if (it.isEmpty()) throw Stop(text(R.string.traxk_file_empty)) }

    /** Sends [bytes] and waits up to [timeoutMs] for the first reply [pick] accepts. */
    private suspend fun <T> request(bytes: ByteArray, label: String, timeoutMs: Long, pick: (Incoming) -> T?): T? = coroutineScope {
        val answer = async(start = CoroutineStart.UNDISPATCHED) { withTimeoutOrNull(timeoutMs) { replies.mapNotNull(pick).first() } }
        if (!connection.send(bytes, label)) {
            answer.cancel()
            throw Stop(text(connection.state.value.whyNotSent))
        }
        answer.await()
    }

    private suspend fun refreshFaces(): List<WatchFace>? =
        request(Watchfaces.listRequest(), "watch face list request", SHORT_MS) { (it as? Incoming.FaceList)?.faces }

    private suspend fun refreshApps(): List<BandApp>? =
        request(QuickApps.listRequest(), "band app list request", SHORT_MS) { (it as? Incoming.AppList)?.apps }

    private suspend fun upload(type: Int, data: ByteArray, what: String) {
        // Let an icon upload that's already waiting finish first.
        var waited = 0
        while (iconUploadBusy() && waited < 10_000) {
            delay(200)
            waited += 200
        }
        _job.value = FileJob.Working(text(R.string.traxk_file_starting))
        bandCancelled = false
        awaitingUploadAnswer = true
        val md5 = DataUpload.md5(data)
        val ack = request(DataUpload.request(type, data), "$what upload request (${data.size} bytes)", SHORT_MS) { (it as? Incoming.UploadAnswer)?.ack }
            ?: throw Stop(text(R.string.traxk_file_upload_no_answer))
        LogBook.i("Band answered the $what upload: errno ${ack.errno}, resume ${ack.resumePosition}, chunk ${ack.chunkSize}")
        if (ack.errno != 0) throw Stop(uploadRefusedText(ack.errno))
        if (ack.md5 != null && !ack.md5.contentEquals(md5)) throw Stop(text(R.string.traxk_file_upload_other))

        // It goes on by itself from what it has of this very file, when an earlier upload was cut.
        val parts = DataUpload.parts(type, data, ack.resumePosition, ack.chunkSize)
        val done = CompletableDeferred<String?>()
        val sending = text(if (ack.resumePosition > 0) R.string.traxk_file_going_on else R.string.traxk_file_sending)
        val there = (ack.resumePosition.toFloat() / data.size).coerceIn(0f, 1f)
        _job.value = FileJob.Working(sending, there * 0.98f)
        val started = connection.sendBulkPaced(
            parts,
            what,
            cancelled = { bandCancelled },
            onProgress = { sent, total -> _job.value = FileJob.Working(sending, (there + (1 - there) * sent / total) * 0.98f) },
            onDone = { done.complete(it) },
        )
        if (!started) throw Stop(text(connection.state.value.whyNotSent))
        done.await()?.let {
            LogBook.w("Sending the $what stopped: $it")
            throw Stop(text(R.string.traxk_file_stopped))
        }
    }

    private fun uploadRefusedText(errno: Int): String = when (errno) {
        UploadAck.BUSY, UploadAck.BUSY_WITH_IT -> text(R.string.traxk_file_busy)
        UploadAck.NO_SPACE -> text(R.string.traxk_file_no_room)
        UploadAck.LOW_BATTERY -> text(R.string.traxk_file_low_battery)
        else -> text(R.string.traxk_file_upload_refused, errno)
    }

    private fun faceStatusText(code: Int, canReplace: Boolean): String = when (code) {
        Watchfaces.BUSY -> text(R.string.traxk_file_busy)
        Watchfaces.NO_SPACE -> if (canReplace) text(R.string.traxk_file_no_room_one) else text(R.string.traxk_file_no_room)
        Watchfaces.LOW_BATTERY -> text(R.string.traxk_file_low_battery)
        Watchfaces.TOO_MANY -> text(R.string.traxk_file_too_many)
        else -> if (canReplace) text(R.string.traxk_file_no_room_one) else text(R.string.traxk_file_face_failed, code)
    }

    fun report(): List<String> = listOf(
        "Watch faces: ${_faces.value?.size ?: "not read"}; apps: ${_apps.value?.size ?: "not read"}; last job: ${_job.value.javaClass.simpleName}",
    )

    private companion object {
        const val SHORT_MS = 8_000L
        const val RESULT_MS = 80_000L

        /** How often the band is asked whether it has the app by now. */
        const val LOOK_MS = 3_000L
    }
}

/**
 * The first value [pick] accepts from now on, waiting up to [timeoutMs] after [work] is done; null when none came.
 * It listens during [work] too: the band can say "installed" before we notice the last part has left.
 */
internal suspend fun <E, T : Any> Flow<E>.firstDuring(timeoutMs: Long, pick: (E) -> T?, work: suspend () -> Unit): T? = coroutineScope {
    val answer = async(start = CoroutineStart.UNDISPATCHED) { mapNotNull(pick).first() }
    work()
    withTimeoutOrNull(timeoutMs) { answer.await() }.also { answer.cancel() }
}
