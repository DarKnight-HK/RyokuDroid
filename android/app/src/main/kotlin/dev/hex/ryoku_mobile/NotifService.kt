package dev.hex.ryoku_mobile

import android.app.Notification
import android.content.ComponentName
import android.graphics.Bitmap
import android.graphics.Canvas
import android.content.Intent
import android.graphics.drawable.Icon
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import java.io.ByteArrayOutputStream

/**
 * Notification access for the control center. Android pushes changes here, so
 * there is no polling: Ryoku is only told when something changes and only
 * reads the list while the control center is open.
 */
class NotifService : NotificationListenerService() {

    override fun onListenerConnected() { instance = this; onChange?.invoke() }
    override fun onCreate() { super.onCreate(); android.util.Log.i("ryoku", "notif service created") }
    override fun onListenerDisconnected() { if (instance === this) instance = null }
    override fun onNotificationPosted(sbn: StatusBarNotification) { onChange?.invoke() }
    override fun onNotificationRemoved(sbn: StatusBarNotification) { onChange?.invoke() }

    companion object {
        @Volatile var instance: NotifService? = null
        @Volatile var lastError: String? = null
        /** Set by the home engine while the control center is open, null otherwise. */
        @Volatile var onChange: (() -> Unit)? = null

        private val labels = HashMap<String, String>()

        private fun appName(s: NotificationListenerService, pkg: String) = labels.getOrPut(pkg) {
            try { s.packageManager.getApplicationLabel(s.packageManager.getApplicationInfo(pkg, 0)).toString() } catch (_: Exception) { pkg }
        }

        /**
         * Everything the stock shade shows: ongoing and silent ones too (in
         * their own section), actions, inline reply, avatars, pictures,
         * progress and the last lines of a conversation. Media notifications
         * are left to the media card.
         */
        fun list(): List<Map<String, Any?>> {
            val s = instance ?: return emptyList()
            val active = try { s.activeNotifications } catch (e: Exception) { lastError = e.toString(); return emptyList() }
            lastError = "raw=${active.size}"
            val ranking = try { s.currentRanking } catch (_: Exception) { null }
            val r = Ranking()
            return active
                .filter { it.notification.flags and Notification.FLAG_GROUP_SUMMARY == 0 }
                .filter { it.notification.extras.getString(Notification.EXTRA_TEMPLATE)?.contains("MediaStyle") != true }
                .filter { it.packageName != s.packageName }
                // nothing to show (Quickstep/launcher bookkeeping and the like)
                .filter { val e = it.notification.extras
                    !e.getCharSequence(Notification.EXTRA_TITLE).isNullOrBlank() ||
                        !e.getCharSequence(Notification.EXTRA_TEXT).isNullOrBlank() ||
                        e.getParcelableArray(Notification.EXTRA_MESSAGES)?.isNotEmpty() == true }
                .sortedByDescending { it.postTime }
                .take(60)
                .map { sbn ->
                    val n = sbn.notification
                    val e = n.extras
                    val silent = ranking?.getRanking(sbn.key, r) == true &&
                        r.importance <= android.app.NotificationManager.IMPORTANCE_LOW
                    val msgs = e.getParcelableArray(Notification.EXTRA_MESSAGES)?.mapNotNull {
                        val b = it as? android.os.Bundle ?: return@mapNotNull null
                        listOf(
                            (b.getCharSequence("sender_person")?.toString() ?: b.getCharSequence("sender")?.toString() ?: ""),
                            b.getCharSequence("text")?.toString() ?: "",
                        )
                    }?.takeLast(4)
                    val pmax = e.getInt(Notification.EXTRA_PROGRESS_MAX, 0)
                    val indet = e.getBoolean(Notification.EXTRA_PROGRESS_INDETERMINATE, false)
                    mapOf(
                        "key" to sbn.key,
                        "pkg" to sbn.packageName,
                        "app" to appName(s, sbn.packageName),
                        "title" to (e.getCharSequence(Notification.EXTRA_TITLE)?.toString()
                            ?: e.getCharSequence(Notification.EXTRA_CONVERSATION_TITLE)?.toString() ?: ""),
                        "text" to (e.getCharSequence(Notification.EXTRA_BIG_TEXT) ?: e.getCharSequence(Notification.EXTRA_TEXT))?.toString(),
                        "sub" to e.getCharSequence(Notification.EXTRA_SUB_TEXT)?.toString(),
                        "time" to sbn.postTime,
                        "clearable" to sbn.isClearable,
                        "ongoing" to sbn.isOngoing,
                        "silent" to silent,
                        "color" to n.color,
                        "icon" to iconBytes(s, n.smallIcon),
                        "large" to (n.getLargeIcon()?.let { bitmapOf(s, it, 96) }),
                        "picture" to ((e.get(Notification.EXTRA_PICTURE) as? Bitmap)?.let { scaled(it, 480) }),
                        "progress" to if (pmax > 0 || indet) listOf(e.getInt(Notification.EXTRA_PROGRESS, 0), pmax, if (indet) 1 else 0) else null,
                        "msgs" to msgs,
                        "actions" to (n.actions ?: emptyArray()).map {
                            mapOf("title" to (it.title?.toString() ?: ""), "reply" to (it.remoteInputs?.any { ri -> ri.allowFreeFormInput } == true))
                        },
                    )
                }
        }

        fun open(key: String): Boolean {
            val s = instance ?: return false
            val sbn = s.activeNotifications.firstOrNull { it.key == key } ?: return false
            return try {
                sbn.notification.contentIntent?.send(null, 0, null, null, null, null, bal())
                if (sbn.notification.flags and Notification.FLAG_AUTO_CANCEL != 0) s.cancelNotification(key)
                true
            } catch (_: Exception) { false }
        }

        /** Background activity starts from a listener need the opt-in on 14+. */
        private fun bal(): android.os.Bundle? = if (android.os.Build.VERSION.SDK_INT >= 34)
            android.app.ActivityOptions.makeBasic().setPendingIntentBackgroundActivityStartMode(
                android.app.ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED).toBundle() else null

        /** Press an action button; with [reply], fill its text field the way the shade does. */
        fun action(key: String, i: Int, reply: String?): Boolean {
            val s = instance ?: return false
            val sbn = s.activeNotifications.firstOrNull { it.key == key } ?: return false
            val a = sbn.notification.actions?.getOrNull(i) ?: return false
            return try {
                val ris = a.remoteInputs
                if (reply != null && ris != null && ris.isNotEmpty()) {
                    val fill = Intent()
                    val res = android.os.Bundle()
                    for (ri in ris) res.putCharSequence(ri.resultKey, reply)
                    android.app.RemoteInput.addResultsToIntent(ris, fill, res)
                    a.actionIntent.send(s, 0, fill, null, null, null, bal())
                } else {
                    a.actionIntent.send(null, 0, null, null, null, null, bal())
                }
                true
            } catch (_: Exception) { false }
        }

        fun snooze(key: String, minutes: Int) { try { instance?.snoozeNotification(key, minutes * 60_000L) } catch (_: Exception) {} }

        private fun bitmapOf(ctx: NotificationListenerService, icon: Icon, size: Int): ByteArray? {
            val d = try { icon.loadDrawable(ctx) } catch (_: Exception) { null } ?: return null
            val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
            d.setBounds(0, 0, size, size)
            d.draw(Canvas(bmp))
            val out = ByteArrayOutputStream()
            bmp.compress(Bitmap.CompressFormat.PNG, 100, out)
            bmp.recycle()
            return out.toByteArray()
        }

        fun dismiss(key: String) { instance?.cancelNotification(key) }
        fun dismissAll() { instance?.cancelAllNotifications() }

        /** DND through the listener: no extra permission needed. */
        fun dnd(on: Boolean) = instance?.requestInterruptionFilter(
            if (on) INTERRUPTION_FILTER_PRIORITY else INTERRUPTION_FILTER_ALL
        )
        fun dndOn() = (instance?.currentInterruptionFilter ?: INTERRUPTION_FILTER_ALL) != INTERRUPTION_FILTER_ALL

        // ---------------------------------------------------------- media

        private fun controller(): MediaController? {
            val s = instance ?: return null
            val msm = s.getSystemService(MediaSessionManager::class.java)
            val sessions = try { msm.getActiveSessions(ComponentName(s, NotifService::class.java)) } catch (_: Exception) { return null }
            return sessions.firstOrNull { it.playbackState?.state == PlaybackState.STATE_PLAYING } ?: sessions.firstOrNull()
        }

        fun media(): Map<String, Any?>? {
            val c = controller() ?: return null
            val m = c.metadata ?: return null
            val art = m.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART) ?: m.getBitmap(MediaMetadata.METADATA_KEY_ART)
            return mapOf(
                "title" to (m.getString(MediaMetadata.METADATA_KEY_TITLE) ?: ""),
                "artist" to (m.getString(MediaMetadata.METADATA_KEY_ARTIST) ?: ""),
                "pkg" to c.packageName,
                "playing" to (c.playbackState?.state == PlaybackState.STATE_PLAYING),
                "art" to art?.let { scaled(it, 160) },
            )
        }

        fun mediaAction(a: String) {
            val t = controller()?.transportControls ?: return
            when (a) {
                "toggle" -> if (controller()?.playbackState?.state == PlaybackState.STATE_PLAYING) t.pause() else t.play()
                "next" -> t.skipToNext()
                "prev" -> t.skipToPrevious()
            }
        }

        private fun scaled(b: Bitmap, size: Int): ByteArray {
            val s = Bitmap.createScaledBitmap(b, size, size * b.height / b.width.coerceAtLeast(1), true)
            val out = ByteArrayOutputStream()
            s.compress(Bitmap.CompressFormat.JPEG, 85, out)
            if (s !== b) s.recycle()
            return out.toByteArray()
        }

        private fun iconBytes(ctx: NotificationListenerService, icon: Icon?): ByteArray? {
            val d = try { icon?.loadDrawable(ctx) } catch (_: Exception) { null } ?: return null
            val bmp = Bitmap.createBitmap(48, 48, Bitmap.Config.ARGB_8888)
            d.setBounds(0, 0, 48, 48)
            d.draw(Canvas(bmp))
            val out = ByteArrayOutputStream()
            bmp.compress(Bitmap.CompressFormat.PNG, 100, out)
            bmp.recycle()
            return out.toByteArray()
        }
    }
}
