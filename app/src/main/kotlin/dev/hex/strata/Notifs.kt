package dev.hex.strata

import android.app.Notification
import android.app.NotificationManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.drawable.Icon
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.util.concurrent.Executors

/** [auth]: the app asks that the phone be unlocked before it runs. */
data class NAction(val title: String, val reply: Boolean, val auth: Boolean = false)

data class Notif(
    val key: String,
    val pkg: String,
    val app: String,
    val title: String,
    val text: String?,
    val sub: String?,
    val time: Long,
    val clearable: Boolean,
    val ongoing: Boolean,
    val silent: Boolean,
    val color: Int,
    val icon: Bitmap?,
    val large: Bitmap?,
    val picture: Bitmap?,
    /** progress, max, indeterminate */
    val progress: Triple<Int, Int, Boolean>?,
    val msgs: List<Pair<String, String>>,
    val actions: List<NAction>,
    /** What it may show on the lock: Notification.VISIBILITY_* after the user's per-channel choice. */
    val vis: Int = Notification.VISIBILITY_PRIVATE,
    /** The app's own redacted title and text for the lock, when it gave one. */
    val pub: Pair<String, String?>? = null,
    /** A running chronometer's base (epoch ms): elapsed since it, or left until it when [countDown]. */
    val chrono: Long? = null,
    val countDown: Boolean = false,
    val category: String? = null,
    /** The app asked for it to be shown as a live update (Android 16 promoted ongoing). */
    val promoted: Boolean = false,
) {
    /**
     * Something happening now that the lock keeps in its live pill rather than
     * among the cards: a running timer or stopwatch, navigation, a call, a
     * transfer with progress, or anything the app promoted as a live update.
     */
    val live: Boolean
        get() = ongoing && (promoted || chrono != null || category in liveKinds || (progress != null && !progress.third && progress.second > 0))
}

private val liveKinds = setOf(Notification.CATEGORY_NAVIGATION, Notification.CATEGORY_CALL, Notification.CATEGORY_STOPWATCH, "progress", "alarm")

data class Media(val title: String, val artist: String, val pkg: String, val playing: Boolean, val art: Bitmap?)

/**
 * Notification access. Android pushes changes to the listener; the list is
 * only read while something on screen shows it (the lock, the control center).
 */
class NotifService : NotificationListenerService() {
    override fun onListenerConnected() { instance = this; Notifs.changed() }
    override fun onListenerDisconnected() { if (instance === this) instance = null }
    override fun onNotificationPosted(sbn: StatusBarNotification) = Notifs.changed()
    override fun onNotificationRemoved(sbn: StatusBarNotification) = Notifs.changed()
    override fun onInterruptionFilterChanged(f: Int) = Notifs.changed()

    companion object {
        @Volatile var instance: NotifService? = null
    }
}

object Notifs {
    private val _list = MutableStateFlow<List<Notif>>(emptyList())
    val list: StateFlow<List<Notif>> = _list

    /** Debug builds (adb): put made-up live items in the list, to see the lock's pill without a real timer. */
    fun debugLive() {
        if (!BuildConfig.HOOKS) return
        val now = System.currentTimeMillis()
        fun fake(key: String, app: String, title: String, text: String, cat: String, chrono: Long?, down: Boolean) = Notif(
            key, "debug.$key", app, title, text, null, now, false, true, false, 0xFF4CAF50.toInt(), null, null, null, null, emptyList(),
            listOf(NAction("Pause", false, false), NAction("Stop", false, false)), Notification.VISIBILITY_PUBLIC, null, chrono, down, cat,
        )
        _list.value = listOf(
            fake("timer", "Clock", "Timer", "5 min timer", Notification.CATEGORY_ALARM, now + 4 * 60_000 + 30_000, true),
            fake("nav", "Maps", "200 m", "Turn left onto Mall Road", Notification.CATEGORY_NAVIGATION, null, false),
        ) + _list.value
    }
    private val _media = MutableStateFlow<Media?>(null)
    val media: StateFlow<Media?> = _media
    private val _dnd = MutableStateFlow(false)
    val dnd: StateFlow<Boolean> = _dnd

    private val io = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())
    private var watchers = 0
    private val labels = HashMap<String, String>()

    /** Something showing notifications came on screen ([on]) or went away. */
    fun watch(on: Boolean) {
        watchers = (watchers + if (on) 1 else -1).coerceAtLeast(0)
        if (on) refresh()
    }

    private val again = Runnable { refresh() }
    /** Bursts (a chat app posting five at once, a progress bar ticking) become one read. */
    fun changed() { if (watchers > 0) { main.removeCallbacks(again); main.postDelayed(again, 150) } }

    /** Built cards by key, with what they were built from: an unchanged notification is not read again. */
    private val built = HashMap<String, Pair<Long, Notif>>()

    /** Notification access granted; rebinds the listener if it was dropped (after an update). */
    fun access(c: Context): Boolean {
        val on = c.getSystemService(NotificationManager::class.java).isNotificationListenerAccessGranted(ComponentName(c, NotifService::class.java))
        if (on && NotifService.instance == null) NotificationListenerService.requestRebind(ComponentName(c, NotifService::class.java))
        return on
    }

    /** The system's "show sensitive content on the lock screen" choice. */
    /** The system's "show notifications on the lock screen" choice. */
    fun showOnLock(c: Context) = Settings.Secure.getInt(c.contentResolver, "lock_screen_show_notifications", 1) == 1

    fun showPrivate(c: Context) = Settings.Secure.getInt(c.contentResolver, "lock_screen_allow_private_notifications", 1) == 1

    fun refresh() {
        val s = NotifService.instance ?: return
        io.execute {
            val l = runCatching { read(s) }.getOrDefault(emptyList())
            val m = runCatching { readMedia() }.getOrNull()
            val d = runCatching { s.currentInterruptionFilter != NotificationListenerService.INTERRUPTION_FILTER_ALL }.getOrDefault(false)
            main.post { _list.value = l; _media.value = m; _dnd.value = d }
        }
    }

    private fun appName(s: Context, pkg: String) = labels.getOrPut(pkg) {
        runCatching { s.packageManager.getApplicationLabel(s.packageManager.getApplicationInfo(pkg, 0)).toString() }.getOrDefault(pkg)
    }

    /**
     * Everything the stock shade shows: ongoing and silent ones too, actions,
     * inline reply, avatars, pictures, progress and the last lines of a
     * conversation. Media notifications are left to the media card.
     */
    private fun read(s: NotificationListenerService): List<Notif> {
        val ranking = runCatching { s.currentRanking }.getOrNull()
        val r = NotificationListenerService.Ranking()
        return s.activeNotifications
            .filter { it.notification.flags and Notification.FLAG_GROUP_SUMMARY == 0 }
            .filter { it.notification.extras.getString(Notification.EXTRA_TEMPLATE)?.contains("MediaStyle") != true }
            .filter { it.packageName != s.packageName }
            .filter {
                val e = it.notification.extras
                !e.getCharSequence(Notification.EXTRA_TITLE).isNullOrBlank() ||
                    !e.getCharSequence(Notification.EXTRA_TEXT).isNullOrBlank() ||
                    e.getParcelableArray(Notification.EXTRA_MESSAGES, android.os.Parcelable::class.java)?.isNotEmpty() == true
            }
            .sortedByDescending { it.postTime }
            .take(60)
            .map { sbn ->
                val stamp = sbn.postTime * 31 + sbn.notification.`when` + sbn.notification.flags +
                    (sbn.notification.extras.getInt(Notification.EXTRA_PROGRESS, 0) shl 8)
                built[sbn.key]?.takeIf { it.first == stamp }?.second ?: card(s, sbn, ranking, r).also { built[sbn.key] = stamp to it }
            }
            .also { l -> val keep = l.mapTo(HashSet()) { it.key }; built.keys.retainAll(keep) }
    }

    private fun card(s: NotificationListenerService, sbn: StatusBarNotification, ranking: NotificationListenerService.RankingMap?, r: NotificationListenerService.Ranking): Notif {
                val n = sbn.notification
                val e = n.extras
                val ranked = ranking?.getRanking(sbn.key, r) == true
                val silent = ranked && r.importance <= NotificationManager.IMPORTANCE_LOW
                val ov = if (ranked) r.lockscreenVisibilityOverride else NotificationListenerService.Ranking.VISIBILITY_NO_OVERRIDE
                val pe = n.publicVersion?.extras
                val msgs = e.getParcelableArray(Notification.EXTRA_MESSAGES, android.os.Parcelable::class.java)?.mapNotNull {
                    val b = it as? android.os.Bundle ?: return@mapNotNull null
                    @Suppress("DEPRECATION")
                    val who = (b.get("sender_person") as? android.app.Person)?.name?.toString() ?: b.getCharSequence("sender")?.toString() ?: ""
                    who to (b.getCharSequence("text")?.toString() ?: "")
                }?.takeLast(4) ?: emptyList()
                val pmax = e.getInt(Notification.EXTRA_PROGRESS_MAX, 0)
                val indet = e.getBoolean(Notification.EXTRA_PROGRESS_INDETERMINATE, false)
                return Notif(
                    key = sbn.key,
                    pkg = sbn.packageName,
                    app = appName(s, sbn.packageName),
                    title = (e.getCharSequence(Notification.EXTRA_TITLE) ?: e.getCharSequence(Notification.EXTRA_CONVERSATION_TITLE))?.toString() ?: "",
                    text = (e.getCharSequence(Notification.EXTRA_BIG_TEXT) ?: e.getCharSequence(Notification.EXTRA_TEXT))?.toString(),
                    sub = e.getCharSequence(Notification.EXTRA_SUB_TEXT)?.toString(),
                    time = sbn.postTime,
                    clearable = sbn.isClearable,
                    ongoing = sbn.isOngoing,
                    silent = silent,
                    color = n.color,
                    icon = n.smallIcon?.let { draw(s, it, 48) },
                    large = n.getLargeIcon()?.let { draw(s, it, 96) },
                    picture = e.getParcelable(Notification.EXTRA_PICTURE, Bitmap::class.java)?.let { scaled(it, 480) },
                    progress = if (pmax > 0 || indet) Triple(e.getInt(Notification.EXTRA_PROGRESS, 0), pmax, indet) else null,
                    msgs = msgs,
                    actions = (n.actions ?: emptyArray()).map { NAction(it.title?.toString() ?: "", it.remoteInputs?.any { ri -> ri.allowFreeFormInput } == true, android.os.Build.VERSION.SDK_INT >= 31 && it.isAuthenticationRequired) },
                    vis = if (ov != NotificationListenerService.Ranking.VISIBILITY_NO_OVERRIDE) ov else n.visibility,
                    pub = pe?.getCharSequence(Notification.EXTRA_TITLE)?.toString()?.takeIf { it.isNotBlank() }?.let { it to pe.getCharSequence(Notification.EXTRA_TEXT)?.toString() },
                    chrono = if (e.getBoolean(Notification.EXTRA_SHOW_CHRONOMETER, false)) n.`when` else null,
                    countDown = e.getBoolean(Notification.EXTRA_CHRONOMETER_COUNT_DOWN, false),
                    category = n.category,
                    promoted = n.flags and 0x00040000 != 0, // Notification.FLAG_PROMOTED_ONGOING (API 36)
                )
    }

    private fun draw(c: Context, icon: Icon, size: Int): Bitmap? {
        val d = runCatching { icon.loadDrawable(c) }.getOrNull() ?: return null
        val b = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        d.setBounds(0, 0, size, size)
        d.draw(Canvas(b))
        return b
    }

    private fun scaled(b: Bitmap, w: Int): Bitmap =
        if (b.width <= w) b else Bitmap.createScaledBitmap(b, w, w * b.height / b.width.coerceAtLeast(1), true)

    // ---------------------------------------------------------- acting on one

    private fun find(key: String) = NotifService.instance?.activeNotifications?.firstOrNull { it.key == key }

    /** Background activity starts from a listener need the opt-in on 14+. */
    private fun bal() = android.app.ActivityOptions.makeBasic()
        .setPendingIntentBackgroundActivityStartMode(android.app.ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED).toBundle()

    fun open(key: String): Boolean {
        val sbn = find(key) ?: return false
        // nothing to open: say so, so the caller can offer something else instead of closing on nothing
        val pi = sbn.notification.contentIntent ?: return false
        return runCatching {
            pi.send(null, 0, null, null, null, null, bal())
            if (sbn.notification.flags and Notification.FLAG_AUTO_CANCEL != 0) NotifService.instance?.cancelNotification(key)
            true
        }.getOrDefault(false)
    }

    /** Press an action button; with [reply], fill its text field the way the shade does. */
    fun action(key: String, i: Int, reply: String?): Boolean {
        val s = NotifService.instance ?: return false
        val a = find(key)?.notification?.actions?.getOrNull(i) ?: return false
        return runCatching {
            val ris = a.remoteInputs
            if (reply != null && !ris.isNullOrEmpty()) {
                val fill = Intent()
                val res = android.os.Bundle()
                for (ri in ris) res.putCharSequence(ri.resultKey, reply)
                android.app.RemoteInput.addResultsToIntent(ris, fill, res)
                a.actionIntent.send(s, 0, fill, null, null, null, bal())
            } else a.actionIntent.send(null, 0, null, null, null, null, bal())
            true
        }.getOrDefault(false)
    }

    fun snooze(key: String, minutes: Int) { runCatching { NotifService.instance?.snoozeNotification(key, minutes * 60_000L) } }
    fun dismiss(key: String) { runCatching { NotifService.instance?.cancelNotification(key) } }
    fun dismissAll() { runCatching { NotifService.instance?.cancelAllNotifications() } }

    /** DND through the listener: no extra permission needed. */
    fun setDnd(on: Boolean) {
        NotifService.instance?.requestInterruptionFilter(
            if (on) NotificationListenerService.INTERRUPTION_FILTER_PRIORITY else NotificationListenerService.INTERRUPTION_FILTER_ALL,
        )
        _dnd.value = on
    }

    // ---------------------------------------------------------- media

    private fun controller(): MediaController? {
        val s = NotifService.instance ?: return null
        val sessions = runCatching { s.getSystemService(MediaSessionManager::class.java).getActiveSessions(ComponentName(s, NotifService::class.java)) }.getOrNull() ?: return null
        return sessions.firstOrNull { it.playbackState?.state == PlaybackState.STATE_PLAYING } ?: sessions.firstOrNull()
    }

    private fun readMedia(): Media? {
        val c = controller() ?: return null
        val m = c.metadata ?: return null
        val art = m.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART) ?: m.getBitmap(MediaMetadata.METADATA_KEY_ART)
        return Media(
            m.getString(MediaMetadata.METADATA_KEY_TITLE) ?: "",
            m.getString(MediaMetadata.METADATA_KEY_ARTIST) ?: "",
            c.packageName,
            c.playbackState?.state == PlaybackState.STATE_PLAYING,
            art?.let { scaled(it, 160) },
        )
    }

    fun mediaAction(a: String) {
        val c = controller() ?: return
        val t = c.transportControls
        when (a) {
            "toggle" -> if (c.playbackState?.state == PlaybackState.STATE_PLAYING) t.pause() else t.play()
            "next" -> t.skipToNext()
            "prev" -> t.skipToPrevious()
        }
        main.postDelayed({ refresh() }, 300)
    }
}
