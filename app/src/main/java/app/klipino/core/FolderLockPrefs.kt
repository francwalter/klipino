package app.klipino.core

import java.util.Base64

/** A delimiter-safe representation of folder labels in transferable preferences. */
object FolderLockPrefs {
    fun encode(folders: Collection<String>): String {
        val unique = LinkedHashMap<String, String>()
        folders.mapNotNull { cleanLabel(it, MAX_FOLDER_LENGTH) }
            .forEach { unique.putIfAbsent(foldCase(it), it) }
        return unique.values.sortedBy(::foldCase).joinToString(".") {
            Base64.getUrlEncoder().withoutPadding().encodeToString(it.toByteArray(Charsets.UTF_8))
        }
    }

    fun decode(value: String?): Set<String> {
        val names = LinkedHashMap<String, String>()
        value.orEmpty().split('.').filter(String::isNotEmpty).forEach { encoded ->
            val name = try {
                cleanLabel(String(Base64.getUrlDecoder().decode(encoded), Charsets.UTF_8), MAX_FOLDER_LENGTH)
            } catch (_: IllegalArgumentException) {
                null
            } ?: return@forEach
            names.putIfAbsent(foldCase(name), name)
        }
        return names.values.toCollection(LinkedHashSet())
    }

    fun union(first: String?, second: String?): String = encode(decode(first) + decode(second))
}
