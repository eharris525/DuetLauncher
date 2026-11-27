package dev.duet.launcher

import android.content.ClipboardManager
import android.content.Context
import android.os.SystemClock
import android.view.accessibility.AccessibilityEvent
import androidx.compose.runtime.mutableStateListOf
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/** A note in Duet Notes. [source] is the package it came from (shared or copied), if any. */
data class Note(
    val id: Long,
    val text: String,
    val source: String?,
    val created: Long,
    val updated: Long,
    val pinned: Boolean = false,
) {
    val title: String get() = text.lineSequence().firstOrNull { it.isNotBlank() }?.trim().orEmpty()
    val body: String get() = text.lineSequence().dropWhile { it.isBlank() }.drop(1).joinToString("\n").trim()
}

/** Duet's own notes, kept in a small JSON file in the app's private storage. */
object NotesStore {
    private val file get() = File(DuetApp.instance.filesDir, "notes.json")
    private var loaded = false
    private val list = mutableStateListOf<Note>()

    /** Pinned first, then most recently changed. */
    val notes: List<Note>
        get() { ensureLoaded(); return list.sortedWith(compareByDescending<Note> { it.pinned }.thenByDescending { it.updated }) }

    fun get(id: Long): Note? { ensureLoaded(); return list.firstOrNull { it.id == id } }

    @Synchronized
    private fun ensureLoaded() {
        if (loaded) return
        loaded = true
        runCatching {
            val arr = JSONArray(file.readText())
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                list += Note(
                    o.getLong("id"), o.getString("text"), o.optString("source").ifEmpty { null },
                    o.getLong("created"), o.getLong("updated"), o.optBoolean("pinned"),
                )
            }
        }
    }

    private fun save() {
        val arr = JSONArray()
        list.forEach { n ->
            arr.put(JSONObject().apply {
                put("id", n.id); put("text", n.text); put("source", n.source ?: "")
                put("created", n.created); put("updated", n.updated); put("pinned", n.pinned)
            })
        }
        runCatching {
            val tmp = File(file.parentFile, "notes.json.tmp")
            tmp.writeText(arr.toString())
            tmp.renameTo(file)
        }
    }

    /** Adds a note; the same text arriving twice in a row (a re-share, a re-copy) is kept once. */
    fun add(text: String, source: String? = null): Note? {
        ensureLoaded()
        val t = text.trim()
        if (t.isEmpty()) return null
        list.maxByOrNull { it.created }?.let { if (it.text.trim() == t) return null }
        val now = System.currentTimeMillis()
        val n = Note(now, t, source, now, now)
        list += n
        save()
        return n
    }

    /** A new empty note to type into (only saved once it has text). */
    fun newBlank(): Note {
        ensureLoaded()
        val now = System.currentTimeMillis()
        return Note(now, "", null, now, now).also { list += it }
    }

    fun update(id: Long, text: String) {
        val i = list.indexOfFirst { it.id == id }
        if (i < 0 || list[i].text == text) return
        list[i] = list[i].copy(text = text, updated = System.currentTimeMillis())
        save()
    }

    fun togglePin(id: Long) {
        val i = list.indexOfFirst { it.id == id }
        if (i < 0) return
        list[i] = list[i].copy(pinned = !list[i].pinned)
        save()
    }

    fun delete(id: Long) {
        list.removeAll { it.id == id }
        save()
    }

    /** Drops a note that was opened but never written in. */
    fun discardIfEmpty(id: Long) {
        if (list.firstOrNull { it.id == id }?.text?.isBlank() == true) delete(id)
    }
}

/**
 * Saves text copied in chosen apps (Claude by default) as notes automatically.
 *
 * Android only lets the app on screen read the clipboard, so the launcher reads it the moment
 * you come back home. To know the copy came from Claude, Duet's accessibility service watches
 * for a tap on a "Copy" control or a "Copied" message in those apps, and also notes which app
 * you were last in.
 */
object ClipCapture {
    @Volatile private var signalAt = 0L
    @Volatile private var signalPkg: String? = null
    @Volatile private var lastApp: String? = null

    private val ignored = setOf("com.android.systemui", "dev.duet.launcher", "com.microsoft.surface.navigationui", "android")

    fun onEvent(e: AccessibilityEvent) {
        val pkg = e.packageName?.toString() ?: return
        when (e.eventType) {
            AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED -> if (pkg !in ignored && !pkg.contains("inputmethod")) lastApp = pkg
            AccessibilityEvent.TYPE_VIEW_CLICKED, AccessibilityEvent.TYPE_NOTIFICATION_STATE_CHANGED -> {
                if (pkg !in DuetApp.instance.prefs.autoSaveApps) return
                val words = (e.text.joinToString(" ") + " " + (e.contentDescription ?: "")).lowercase()
                if ("copy" in words || "copied" in words) { signalAt = SystemClock.elapsedRealtime(); signalPkg = pkg }
            }
        }
    }

    /** Copies [text] from inside Duet, marked as already seen so it isn't saved back as a new note. */
    fun copyOwn(ctx: Context, text: String) {
        val cm = ctx.getSystemService(ClipboardManager::class.java) ?: return
        cm.setPrimaryClip(android.content.ClipData.newPlainText("Note", text))
        val clip = runCatching { cm.primaryClip }.getOrNull() ?: return
        DuetApp.instance.prefs.lastClipKey = "${clip.description.timestamp}|${text.trim().hashCode()}"
    }

    /** Back on the home screen: save the clipboard if it's a new copy from one of the chosen apps. */
    fun check(ctx: Context) {
        val prefs = DuetApp.instance.prefs
        if (!prefs.autoSaveCopies) return
        val cm = ctx.getSystemService(ClipboardManager::class.java) ?: return
        val clip = runCatching { cm.primaryClip }.getOrNull() ?: return
        if (clip.itemCount == 0) return
        val text = clip.getItemAt(0).coerceToText(ctx)?.toString()?.trim().orEmpty()
        if (text.isEmpty()) return
        val key = "${clip.description.timestamp}|${text.hashCode()}"
        if (key == prefs.lastClipKey) return
        prefs.lastClipKey = key
        val recentSignal = signalPkg.takeIf { SystemClock.elapsedRealtime() - signalAt < 10 * 60_000 }
        val visited = lastApp
        // Each trip away from home counts once: the next copy needs another visit to the app.
        signalPkg = null; lastApp = null
        val source = recentSignal ?: visited?.takeIf { it in prefs.autoSaveApps } ?: return
        if (NotesStore.add(text, source) != null) {
            android.widget.Toast.makeText(ctx, "Saved to Duet Notes", android.widget.Toast.LENGTH_SHORT).show()
        }
    }
}
