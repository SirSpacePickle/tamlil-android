package com.sirspacepickle.tamlil.data

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

data class Entry(
    val id: Long,
    val time: Long,
    val text: String,
    val audioSeconds: Double,
    val processingSeconds: Double,
    val model: String,
    val hash: String = "",
    val from: String = "",
    val loadSeconds: Double = 0.0,
    /** Wall time from tapping Share until the text was ready (0 for entries made before 1.12). */
    val totalSeconds: Double = 0.0,
)

object History {
    private val _items = MutableStateFlow<List<Entry>>(emptyList())
    val items: StateFlow<List<Entry>> = _items
    private var file: File? = null

    @Synchronized
    fun init(ctx: Context) {
        if (file != null) return
        file = File(ctx.filesDir, "history.json")
        _items.value = runCatching {
            val arr = JSONArray(file!!.readText())
            (0 until arr.length()).map { i ->
                val o = arr.getJSONObject(i)
                Entry(o.getLong("id"), o.getLong("time"), o.getString("text"),
                    o.optDouble("audio", 0.0), o.optDouble("proc", 0.0), o.optString("model"), o.optString("hash"), o.optString("from"), o.optDouble("load", 0.0), o.optDouble("total", 0.0))
            }
        }.getOrDefault(emptyList())
    }

    @Synchronized
    fun add(e: Entry) {
        // one transcript per (audio, model): re-running the same model replaces it, other models are kept
        _items.value = listOf(e) + _items.value.filterNot {
            e.hash.isNotEmpty() && it.hash == e.hash && it.model == e.model
        }
        save()
    }

    /** A previous transcript of this audio made with this model, if any. */
    fun findByHash(hash: String, model: String): Entry? =
        if (hash.isEmpty()) null else _items.value.firstOrNull { it.hash == hash && it.model == model }

    /** History grouped by audio: newest recording first, newest transcript first within it. */
    fun grouped(items: List<Entry>): List<List<Entry>> {
        val groups = LinkedHashMap<String, MutableList<Entry>>()
        items.forEach { e -> groups.getOrPut(e.hash.ifEmpty { "id:${e.id}" }) { mutableListOf() } += e }
        return groups.values.toList()
    }

    @Synchronized
    fun remove(id: Long) { _items.value = _items.value.filterNot { it.id == id }; save() }

    @Synchronized
    fun clear() { _items.value = emptyList(); save() }

    private fun save() {
        val arr = JSONArray()
        _items.value.forEach {
            arr.put(JSONObject().put("id", it.id).put("time", it.time).put("text", it.text)
                .put("audio", it.audioSeconds).put("proc", it.processingSeconds).put("model", it.model).put("hash", it.hash).put("from", it.from).put("load", it.loadSeconds).put("total", it.totalSeconds))
        }
        file?.writeText(arr.toString())
    }
}
