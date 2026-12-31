package app.klipino.ui

import android.app.Activity
import android.content.Context
import android.graphics.drawable.LayerDrawable
import android.os.SystemClock
import android.view.Gravity
import android.widget.TextView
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

    /** A lock change that removes protection requires fresh phone authentication, even if the folder is already open. */
    fun authorizeProtectionChange(activity: Activity, done: (Boolean) -> Unit) {
        if (!AppLock.available(activity)) {
            Toast.makeText(activity, R.string.folder_lock_screen_lock_required, Toast.LENGTH_LONG).show()
            done(false)
            return
        }
        AppLock.authenticate(activity, done)
    }

    fun signature(context: Context): List<Any> {
        val settings = AppSettings(context)
        return listOf(settings.folderLockEnabled, FolderLockPrefs.encode(settings.folderLockFolders),
            FolderLockPrefs.encode(lockedFolders(context)))
    }

    /** Adds a stateful lock mark to a folder chip without replacing its colour or ripple. */
    fun decorateChip(context: Context, chip: TextView, folder: String) {
        if (!isConfigured(context, folder)) return
        val density = context.resources.displayMetrics.density
        val locked = isLocked(context, folder)
        val size = (18 * density).toInt()
        val inset = (8 * density).toInt()
        val mark = requireNotNull(context.getDrawable(if (locked) R.drawable.ic_folder_lock_closed else R.drawable.ic_folder_lock_open))
            .mutate().apply { setTint(chip.currentTextColor) }
        val background = requireNotNull(chip.background)
        chip.background = LayerDrawable(arrayOf(background, mark)).apply {
            setLayerWidth(1, size)
            setLayerHeight(1, size)
            setLayerGravity(1, Gravity.END or Gravity.CENTER_VERTICAL)
            setLayerInsetRelative(1, 0, 0, inset, 0)
        }
        chip.setPaddingRelative(chip.paddingStart, chip.paddingTop, chip.paddingEnd + size + inset, chip.paddingBottom)
        chip.stateDescription = context.getString(if (locked) R.string.folder_locked_state else R.string.folder_unlocked_state)
    }

    private const val REBUILD_MS = 3_000L
}
