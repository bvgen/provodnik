package ru.vladimir.reader

import android.content.Context
import android.net.Uri

/** Недавние файлы и место, где остановился читать. Хранится только на телефоне. */
class Prefs(ctx: Context) {
    private val sp = ctx.getSharedPreferences("reader", Context.MODE_PRIVATE)

    data class Recent(val uri: Uri, val name: String)

    fun recents(): List<Recent> =
        (sp.getString("recent", "") ?: "").lines().mapNotNull { line ->
            val tab = line.indexOf('\t')
            if (tab <= 0) null else Recent(Uri.parse(line.substring(0, tab)), line.substring(tab + 1))
        }

    fun addRecent(uri: Uri, name: String) {
        val list = listOf(Recent(uri, name)) + recents().filter { it.uri != uri }
        save(list.take(20))
    }

    fun removeRecent(uri: Uri) = save(recents().filter { it.uri != uri })

    private fun save(list: List<Recent>) {
        sp.edit().putString(
            "recent",
            list.joinToString("\n") { it.uri.toString() + "\t" + it.name.replace('\n', ' ').replace('\t', ' ') },
        ).apply()
    }

    fun lastPage(key: String): Int = sp.getInt("page:$key", 0)
    fun setLastPage(key: String, page: Int) { sp.edit().putInt("page:$key", page).apply() }

    fun lastScroll(key: String): Float = sp.getFloat("scroll:$key", 0f)
    fun setLastScroll(key: String, v: Float) { sp.edit().putFloat("scroll:$key", v).apply() }

    var textZoom: Int
        get() = sp.getInt("textZoom", 100)
        set(v) { sp.edit().putInt("textZoom", v).apply() }
}
