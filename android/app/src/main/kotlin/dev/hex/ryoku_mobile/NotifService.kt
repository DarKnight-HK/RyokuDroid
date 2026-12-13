package dev.hex.ryoku_mobile

import android.app.Notification
import android.content.ComponentName
import android.graphics.Bitmap
import android.graphics.Canvas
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

        fun list(): List<Map<String, Any?>> {
            val s = instance ?: return emptyList()
            val active = try { s.activeNotifications } catch (e: Exception) { lastError = e.toString(); return emptyList() }
            lastError = "raw=${active.size}"
            return active
                .filter { it.isClearable || it.notification.category == Notification.CATEGORY_CALL }
                .filter { it.notification.flags and Notification.FLAG_GROUP_SUMMARY == 0 }
                .sortedByDescending { it.postTime }
                .take(30)
                .map { sbn ->
                    val n = sbn.notification
                    val e = n.extras
                    mapOf(
                        "key" to sbn.key,
                        "pkg" to sbn.packageName,
                        "title" to (e.getCharSequence(Notification.EXTRA_TITLE)?.toString() ?: ""),
                        "text" to (e.getCharSequence(Notification.EXTRA_BIG_TEXT) ?: e.getCharSequence(Notification.EXTRA_TEXT))?.toString(),
                        "time" to sbn.postTime,
                        "clearable" to sbn.isClearable,
                        "icon" to iconBytes(s, n.smallIcon),
                    )
                }
        }

        fun open(key: String): Boolean {
            val s = instance ?: return false
            val sbn = s.activeNotifications.firstOrNull { it.key == key } ?: return false
            return try {
                sbn.notification.contentIntent?.send()
                if (sbn.notification.flags and Notification.FLAG_AUTO_CANCEL != 0) s.cancelNotification(key)
                true
            } catch (_: Exception) { false }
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
