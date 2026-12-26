package app.klipino.ui

import android.app.Activity
import android.content.Context
import android.graphics.drawable.Drawable
import android.graphics.drawable.LayerDrawable
import android.os.SystemClock
import android.view.Gravity
import android.widget.Toast
import app.klipino.R
import app.klipino.core.FolderLockPrefs
import app.klipino.core.foldCase

/** Process-local visibility gate for folders; the history itself remains encrypted by PrivateHistory. */
object FolderLock {
    private val open = LinkedHashSet<String>()
    private var showing = 0
    private var leftAt = 0L
    private var rebuilding = false

    /** A screen showing history came forward; returns true when this visit expired an unlock. */
    @Synchronized fun shown(context: Context): Boolean {
        val wasOpen = open.isNotEmpty()
        if (showing == 0) {
            if (!AppLock.available(context)) open.clear()
            else if (leftAt != 0L) {
                val away = SystemClock.elapsedRealtime() - leftAt
                if (away >= AppSettings(context).folderLockAfter * 60_000L && !(rebuilding && away < REBUILD_MS)) open.clear()
            }
        }
        showing++
        leftAt = 0L
        rebuilding = false
        return wasOpen && open.isEmpty()
    }

    /** The screen went away; [rebuilding] marks a configuration change, not leaving the app. */
    @Synchronized fun left(rebuilding: Boolean = false) {
        showing = (showing - 1).coerceAtLeast(0)
        if (showing == 0) {
            leftAt = SystemClock.elapsedRealtime()
            this.rebuilding = rebuilding
        }
    }

    @Synchronized fun configurationChanged() { open.clear() }

    @Synchronized fun reconcile(context: Context, folders: Collection<String>) {
        val settings = AppSettings(context)
        settings.reconcileFolderLocks(folders)
        val current = settings.folderLockFolders.mapTo(HashSet()) { foldCase(it) }
        open.retainAll(current)
    }

    fun configuredFolders(context: Context): Set<String> {
        val settings = AppSettings(context)
        return if (settings.folderLockEnabled) settings.folderLockFolders else emptySet()
    }

    @Synchronized fun lockedFolders(context: Context): Set<String> {
        val settings = AppSettings(context)
        if (!settings.folderLockEnabled) return emptySet()
        if (!AppLock.available(context)) open.clear()
        return settings.folderLockFolders.filterTo(LinkedHashSet()) { foldCase(it) !in open }
    }

    fun isConfigured(context: Context, folder: String?): Boolean =
        folder != null && configuredFolders(context).any { it.equals(folder, ignoreCase = true) }

    fun isLocked(context: Context, folder: String?): Boolean =
        folder != null && lockedFolders(context).any { it.equals(folder, ignoreCase = true) }

    fun authorize(activity: Activity, folder: String, done: (Boolean) -> Unit) {
        if (!isConfigured(activity, folder) || !isLocked(activity, folder)) {
            done(true)
            return
        }
        if (!AppLock.available(activity)) {
            Toast.makeText(activity, R.string.folder_lock_screen_lock_required, Toast.LENGTH_LONG).show()
            done(false)
            return
        }
        AppLock.authenticate(activity) { authenticated ->
            if (authenticated && isConfigured(activity, folder)) synchronized(this) { open += foldCase(folder) }
            done(authenticated && isConfigured(activity, folder))
        }
    }

    fun signature(context: Context): List<Any> {
        val settings = AppSettings(context)
        return listOf(settings.folderLockEnabled, FolderLockPrefs.encode(settings.folderLockFolders),
            FolderLockPrefs.encode(lockedFolders(context)))
    }

    /** Draws a faint key over a folder chip without replacing its colour or ripple. */
    fun watermark(context: Context, background: Drawable, folder: String, labelColor: Int): Drawable {
        if (!isConfigured(context, folder)) return background
        val density = context.resources.displayMetrics.density
        val size = (32 * density).toInt()
        val key = context.getDrawable(R.drawable.ic_key)?.mutate()?.apply {
            setTint(context.getColor(R.color.muted))
            alpha = 70
        } ?: return background
        val layers = arrayListOf(background, key)
        if (isLocked(context, folder)) {
            val border = android.graphics.drawable.GradientDrawable().apply {
                setColor(android.graphics.Color.TRANSPARENT)
                cornerRadius = 18 * density
                setStroke((3 * density).toInt().coerceAtLeast(1), labelColor)
            }
            layers += border
        }
        return LayerDrawable(layers.toTypedArray()).apply {
            setLayerWidth(1, size)
            setLayerHeight(1, size)
            setLayerGravity(1, Gravity.CENTER)
            if (layers.size > 2) setLayerInset(2, 0, (6 * density).toInt(), 0, (6 * density).toInt())
        }
    }

    private const val REBUILD_MS = 3_000L
}
