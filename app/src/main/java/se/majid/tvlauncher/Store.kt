package se.majid.tvlauncher

import android.content.Context
import org.json.JSONArray

/** Persists the picked apps, picked inputs and the last focused tile. */
class Store(context: Context) {
    private val prefs = context.getSharedPreferences("launcher", Context.MODE_PRIVATE)

    var apps: List<String>
        get() = readList(KEY_APPS)
        set(value) = writeList(KEY_APPS, value)

    var inputs: List<String>
        get() = readList(KEY_INPUTS)
        set(value) = writeList(KEY_INPUTS, value)

    var lastSelection: String?
        get() = prefs.getString(KEY_LAST, null)
        set(value) {
            prefs.edit().putString(KEY_LAST, value).apply()
        }

    private fun readList(key: String): List<String> {
        val raw = prefs.getString(key, null) ?: return emptyList()
        return try {
            val arr = JSONArray(raw)
            List(arr.length()) { arr.getString(it) }
        } catch (e: Exception) {
            emptyList()
        }
    }

    private fun writeList(key: String, list: List<String>) {
        val arr = JSONArray()
        list.forEach { arr.put(it) }
        prefs.edit().putString(key, arr.toString()).apply()
    }

    private companion object {
        const val KEY_APPS = "apps"
        const val KEY_INPUTS = "inputs"
        const val KEY_LAST = "last_selection"
    }
}
