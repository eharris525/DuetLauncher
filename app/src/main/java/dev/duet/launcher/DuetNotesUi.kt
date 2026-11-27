package dev.duet.launcher

import android.content.Intent
import android.text.format.DateUtils
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** The notes page when it shows Duet's own notes: a searchable list of cards, and the editor. */
@Composable
fun DuetNotesPage(activity: MainActivity) {
    val ui = activity.ui
    val tint = accent
    val editing = ui.editingNote?.let { NotesStore.get(it) }
    Box(
        Modifier.fillMaxSize()
            .background(Brush.verticalGradient(listOf(Color(0xFA101114), Color(0xF2101114))))
            .background(Brush.horizontalGradient(listOf(tint.copy(alpha = 0.10f), Color.Transparent)))
    ) {
        if (editing != null) NoteEditor(activity, editing) else NotesList(activity)
    }
}

@Composable
private fun NotesList(activity: MainActivity) {
    val ui = activity.ui
    val tint = accent
    var query by remember { mutableStateOf("") }
    val all = NotesStore.notes
    val shown = if (query.isBlank()) all else all.filter { it.text.contains(query.trim(), ignoreCase = true) }

    Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.statusBars).padding(horizontal = 22.dp)) {
        Row(Modifier.fillMaxWidth().padding(top = 18.dp, bottom = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Notes", style = OnWallpaper, fontSize = 30.sp, fontWeight = FontWeight.SemiBold)
                Text(
                    "Duet Notes · ${all.size} note${if (all.size == 1) "" else "s"}",
                    color = Color.White.copy(alpha = 0.7f), fontSize = 13.sp,
                    modifier = Modifier.padding(top = 4.dp).clip(RoundedCornerShape(50)).clickable { ui.notesChoosing = true }
                        .background(Color.White.copy(alpha = 0.08f)).padding(horizontal = 12.dp, vertical = 4.dp),
                )
            }
            NotePill("+ New", tint, filled = true) { ui.editingNote = NotesStore.newBlank().id }
        }

        // Search.
        Box(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(Color.White.copy(alpha = 0.07f))
                .padding(horizontal = 16.dp, vertical = 11.dp)
        ) {
            if (query.isEmpty()) Text("Search notes", color = Color.White.copy(alpha = 0.4f), fontSize = 15.sp)
            BasicTextField(query, { query = it }, Modifier.fillMaxWidth(), singleLine = true,
                textStyle = TextStyle(color = Color.White, fontSize = 15.sp), cursorBrush = SolidColor(tint))
        }
        Spacer(Modifier.height(12.dp))

        if (all.isEmpty()) {
            Column(Modifier.fillMaxWidth().padding(top = 28.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Text("Nothing here yet", style = OnWallpaper, fontSize = 18.sp, fontWeight = FontWeight.Medium)
                Text(
                    "Tap + New, or send things here:\n• Share any text to \"Duet Notes\"\n• Copy a reply in Claude, then come back home: it's saved automatically",
                    color = Color.White.copy(alpha = 0.65f), fontSize = 14.sp, modifier = Modifier.padding(top = 8.dp),
                )
            }
        } else LazyColumn(
            Modifier.fillMaxSize().imePadding(),
            verticalArrangement = Arrangement.spacedBy(10.dp),
            contentPadding = PaddingValues(bottom = 32.dp),
        ) {
            items(shown, key = { it.id }) { n -> NoteCard(n) { ui.editingNote = n.id } }
            if (shown.isEmpty()) item { Text("No notes match \"$query\".", color = Color.White.copy(alpha = 0.6f), fontSize = 14.sp) }
        }
    }
}

/** A note as a card: where it came from and when, its first line, and a few lines of the rest. */
@Composable
internal fun NoteCard(n: Note, onClick: () -> Unit) {
    val ctx = LocalContext.current
    val tint = accent
    val app = remember(n.source) { n.source?.let { s -> DuetApp.instance.apps.all.firstOrNull { it.component.packageName == s } } }
    val retro = DuetApp.instance.prefs.surfaceStyle == SurfaceStyle.RETRO
    val shape = RoundedCornerShape(18.dp)
    Column(
        Modifier.fillMaxWidth().clip(shape)
            .background(if (retro) RetroPanel else Color.White.copy(alpha = 0.07f))
            .border(if (retro) 2.dp else 1.dp, if (retro) RetroEdge else if (n.pinned) tint.copy(alpha = 0.6f) else Color.White.copy(alpha = 0.08f), shape)
            .clickable(onClick = onClick)
            .padding(14.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (app != null) { AppIcon(app, 16); Spacer(Modifier.width(6.dp)) }
            Text(
                listOfNotNull(
                    n.source?.let { "From " + (app?.label ?: NotesPage.appLabel(ctx, it)) },
                    DateUtils.getRelativeTimeSpanString(n.updated, System.currentTimeMillis(), DateUtils.MINUTE_IN_MILLIS).toString(),
                ).joinToString(" · "),
                color = Color.White.copy(alpha = 0.5f), fontSize = 11.sp, modifier = Modifier.weight(1f), maxLines = 1,
            )
            if (n.pinned) Box(Modifier.size(8.dp).clip(CircleShape).background(tint))
        }
        Spacer(Modifier.height(6.dp))
        Text(n.title.ifEmpty { "Empty note" }, color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
        if (n.body.isNotEmpty()) Text(n.body, color = Color.White.copy(alpha = 0.7f), fontSize = 14.sp, maxLines = 4, overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(top = 4.dp))
    }
}

/** Full-page editor; changes are saved as you type. */
@Composable
internal fun NoteEditor(activity: MainActivity, note: Note) {
    val ui = activity.ui
    val ctx = LocalContext.current
    val tint = accent
    var text by remember(note.id) { mutableStateOf(note.text) }
    val focus = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    fun close() { keyboard?.hide(); NotesStore.discardIfEmpty(note.id); ui.editingNote = null }
    BackHandler { close() }
    LaunchedEffect(note.id) { if (note.text.isEmpty()) { focus.requestFocus(); keyboard?.show() } }

    Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.statusBars).imePadding().padding(horizontal = 18.dp)) {
        Row(Modifier.fillMaxWidth().padding(vertical = 12.dp), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            NotePill("‹ Notes", tint) { close() }
            Spacer(Modifier.weight(1f))
            NotePill(if (note.pinned) "Unpin" else "Pin", tint) { NotesStore.togglePin(note.id) }
            NotePill("Copy", tint) {
                ClipCapture.copyOwn(ctx, text)
            }
            NotePill("Share", tint) {
                runCatching {
                    ctx.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text), "Share note")
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                }
            }
            NotePill("Delete", Color(0xFFFF8A80)) { keyboard?.hide(); NotesStore.delete(note.id); ui.editingNote = null }
        }
        Box(
            Modifier.fillMaxWidth().weight(1f).clip(RoundedCornerShape(20.dp)).background(Color.White.copy(alpha = 0.05f)).padding(18.dp)
        ) {
            if (text.isEmpty()) Text("Start typing…", color = Color.White.copy(alpha = 0.35f), fontSize = 17.sp)
            BasicTextField(
                text, { text = it; NotesStore.update(note.id, it) },
                Modifier.fillMaxSize().focusRequester(focus),
                textStyle = TextStyle(color = Color.White, fontSize = 17.sp, lineHeight = 25.sp, fontFamily = LocalDuetFont.current),
                cursorBrush = SolidColor(tint),
            )
        }
        Spacer(Modifier.height(16.dp))
    }
}

@Composable
internal fun NotePill(label: String, tint: Color, filled: Boolean = false, onClick: () -> Unit) {
    Text(
        label, color = if (filled) Color(0xFF101216) else Color.White, fontSize = 13.sp, fontWeight = FontWeight.Medium,
        modifier = Modifier.clip(RoundedCornerShape(50))
            .background(if (filled) tint else Color.Black.copy(alpha = 0.45f))
            .border(1.dp, if (filled) Color.Transparent else tint.copy(alpha = 0.5f), RoundedCornerShape(50))
            .clickable(onClick = onClick).padding(horizontal = 14.dp, vertical = 7.dp),
    )
}
