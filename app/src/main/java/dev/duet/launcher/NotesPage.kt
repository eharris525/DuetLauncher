package dev.duet.launcher

import android.appwidget.AppWidgetProviderInfo
import android.content.Context
import android.content.pm.LauncherApps
import android.os.UserManager
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalViewConfiguration
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.abs

/**
 * The notes page, one swipe right of the home screen. It's Duet's own page, filled from the
 * notes or AI app the user picks: that app's widgets (its notes, lists, recent chats) and its
 * quick actions ("New note", "Voice note"...).
 */
object NotesPage {
    /** Notes and AI apps, offered first when choosing. */
    private val known = listOf(
        "com.google.android.keep", "com.microsoft.office.onenote", "notion.id", "md.obsidian",
        "com.evernote", "com.samsung.android.app.notes", "com.google.android.apps.labs.language.tailwind",
        "com.google.android.apps.bard", "com.openai.chatgpt", "com.anthropic.claude", "com.microsoft.copilot",
        "ai.perplexity.app.android", "com.microsoft.todos", "com.todoist", "com.ticktick.task",
        "net.cozic.joplin", "com.automattic.simplenote", "com.google.android.apps.docs.editors.docs",
    )

    data class Choice(val pkg: String, val label: String, val widgets: Int)

    fun appLabel(ctx: Context, pkg: String): String =
        if (pkg.isEmpty()) "Duet Notes" else runCatching {
            ctx.packageManager.let { it.getApplicationLabel(it.getApplicationInfo(pkg, 0)).toString() }
        }.getOrDefault(pkg)

    fun providers(ctx: Context, pkg: String): List<AppWidgetProviderInfo> {
        val um = ctx.getSystemService(UserManager::class.java)
        val wm = android.appwidget.AppWidgetManager.getInstance(ctx)
        return um.userProfiles.flatMap { wm.getInstalledProvidersForProfile(it) }.filter { it.provider.packageName == pkg }
    }

    /** Apps that can fill the page: known notes/AI apps first, then any app with widgets. */
    fun choices(ctx: Context): List<Choice> {
        val um = ctx.getSystemService(UserManager::class.java)
        val wm = android.appwidget.AppWidgetManager.getInstance(ctx)
        val counts = um.userProfiles.flatMap { wm.getInstalledProvidersForProfile(it) }.groupingBy { it.provider.packageName }.eachCount()
        val installed = DuetApp.instance.apps.all.map { it.component.packageName }.toSet()
        val pkgs = (known.filter { it in installed } + counts.keys.filter { it in installed }.sortedBy { appLabel(ctx, it).lowercase() }).distinct()
        return pkgs.filter { it != ctx.packageName }.map { Choice(it, appLabel(ctx, it), counts[it] ?: 0) }
    }
}

/** A page that slides in from the left of the home screen. */
class HomePage(
    val key: String,
    /** Stay composed while hidden (hosted widgets would otherwise be torn down each time). */
    val keepAlive: Boolean = false,
    val content: @Composable () -> Unit,
)

/**
 * Wraps the home screen: each swipe right slides the next page in from the left (in single-screen
 * mode: widgets, then notes), each swipe left (or Back) goes back one. On home, things inside (app
 * rows, widgets) get first go at a sideways swipe; on a page, the pager takes sideways swipes even
 * over its widgets. [gestures] off keeps the current page but ignores swipes (editing widgets).
 */
@Composable
fun HomePager(activity: MainActivity, pages: List<HomePage>, gestures: Boolean = true, content: @Composable BoxScope.() -> Unit) {
    if (pages.isEmpty()) { Box(content = content); return }
    val ui = activity.ui
    val scope = rememberCoroutineScope()
    val slop = LocalViewConfiguration.current.touchSlop
    val last = pages.size
    // Which page is showing, by key, so a layout change (single <-> dual) can't land on the wrong one.
    val page = (pages.indexOfFirst { it.key == ui.homePage } + 1).coerceIn(0, last)
    val springSpec = spring<Float>(dampingRatio = 0.9f, stiffness = 420f)
    fun go(to: Int) { ui.homePage = if (to <= 0) null else pages[to.coerceAtMost(last) - 1].key }
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val width = constraints.maxWidth.toFloat().coerceAtLeast(1f)
        val pos = remember { Animatable(page.toFloat()) }
        LaunchedEffect(page) { pos.animateTo(page.toFloat(), springSpec) }
        LaunchedEffect(Unit) { androidx.compose.runtime.snapshotFlow { pos.value }.collect { ui.notesProgress = it.coerceAtMost(1f) } }
        androidx.compose.runtime.DisposableEffect(Unit) { onDispose { ui.notesProgress = 0f } }
        BackHandler(page > 0 && gestures) { go(page - 1) } // while editing, Back ends the edit first

        Box(
            // Clipped: on a spanned Duo the sliding home pane mustn't spill onto the other screen.
            Modifier.fillMaxSize().clipToBounds().pointerInput(pages.map { it.key }, gestures) {
                if (!gestures) return@pointerInput
                awaitEachGesture {
                    val at = (pages.indexOfFirst { it.key == ui.homePage } + 1).coerceIn(0, last)
                    val pass = if (at > 0) PointerEventPass.Initial else PointerEventPass.Main
                    val down = awaitFirstDown(requireUnconsumed = false, pass = pass)
                    var total = Offset.Zero
                    var dragging = false
                    var lastDx = 0f
                    while (true) {
                        val e = awaitPointerEvent(pass)
                        val c = e.changes.firstOrNull { it.id == down.id } ?: break
                        if (!c.pressed) break
                        val d = c.positionChange()
                        if (!dragging) {
                            if (at == 0 && c.isConsumed) break // something inside took it
                            total += d
                            if (abs(total.y) > slop && abs(total.y) > abs(total.x)) break // vertical: not ours
                            if (abs(total.x) > slop && abs(total.x) > abs(total.y) * 1.5f) {
                                // Right goes on to the next page (if any), left goes back (if not home).
                                if (total.x > 0 && at == last) break
                                if (total.x < 0 && at == 0) break
                                dragging = true
                            } else continue
                        }
                        c.consume()
                        lastDx = d.x
                        val v = (pos.value + d.x / width).coerceIn((at - 1).coerceAtLeast(0).toFloat(), (at + 1).coerceAtMost(last).toFloat())
                        scope.launch { pos.snapTo(v) }
                    }
                    if (dragging) {
                        val to = when {
                            abs(lastDx) > 18f -> if (lastDx > 0) at + 1 else at - 1
                            pos.value > at + 0.3f -> at + 1
                            pos.value < at - 0.3f -> at - 1
                            else -> at
                        }.coerceIn(0, last)
                        if (to == at) scope.launch { pos.animateTo(at.toFloat(), springSpec) } else go(to)
                    }
                }
            }
        ) {
            // Each layer slides a little aside and dims as the one above it comes in.
            fun covered(level: Int) = (pos.value - level).coerceIn(0f, 1f)
            Box(Modifier.fillMaxSize().graphicsLayer {
                val k = covered(0)
                translationX = k * width * 0.22f
                alpha = 1f - 0.7f * k
            }, content = content)
            pages.forEachIndexed { i, p ->
                val level = i + 1
                val showing = pos.value > level - 1 + 0.001f && pos.value < level + 1 - 0.001f
                if (showing || p.keepAlive) {
                    key(p.key) {
                        Box(Modifier.fillMaxSize().graphicsLayer {
                            if (!showing) { translationX = -width * 2; alpha = 0f; return@graphicsLayer }
                            val k = covered(level)
                            translationX = if (pos.value < level) (pos.value - level) * width else k * width * 0.22f
                            alpha = 1f - 0.7f * k
                        }) { p.content() }
                    }
                }
            }
        }
    }
}

/** The notes page as a [HomePager] page. */
fun notesHomePage(activity: MainActivity) = HomePage("notes") { NotesPageContent(activity) }

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun NotesPageContent(activity: MainActivity) {
    val prefs = DuetApp.instance.prefs
    val ctx = LocalContext.current
    val pkg = prefs.notesApp
    // Duet's own notes unless another app was chosen (they still show under its widgets).
    if (pkg.isEmpty()) { DuetNotesPage(activity); return }
    val open = activity.ui.editingNote?.let { NotesStore.get(it) }
    val app = remember(pkg) { DuetApp.instance.apps.all.firstOrNull { it.component.packageName == pkg } }
    val ui = activity.ui
    var editing by remember { mutableStateOf(false) }
    val tint = accent
    val shortcuts by produceState(emptyList<Pair<android.content.pm.ShortcutInfo, androidx.compose.ui.graphics.ImageBitmap?>>(), pkg) {
        value = if (app == null) emptyList() else withContext(Dispatchers.IO) { appShortcuts(ctx, app) }
    }

    Box(
        Modifier.fillMaxSize()
            .background(Brush.verticalGradient(listOf(Color(0xFA101114), Color(0xF2101114))))
            .background(Brush.horizontalGradient(listOf(tint.copy(alpha = 0.10f), Color.Transparent)))
    ) {
        Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.statusBars).padding(horizontal = 22.dp)) {
            // Header.
            Row(Modifier.fillMaxWidth().padding(top = 18.dp, bottom = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Notes", style = OnWallpaper, fontSize = 30.sp, fontWeight = FontWeight.SemiBold)
                    Row(
                        Modifier.padding(top = 4.dp).clip(RoundedCornerShape(50)).clickable { ui.notesChoosing = true }
                            .background(Color.White.copy(alpha = 0.08f)).padding(start = 6.dp, end = 12.dp, top = 4.dp, bottom = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        if (app != null) { AppIcon(app, 20); Spacer(Modifier.width(6.dp)) }
                        Text(if (app != null) "From ${app.label}" else "Choose an app", color = Color.White.copy(alpha = 0.8f), fontSize = 13.sp)
                    }
                }
                if (app != null) {
                    PagePill(if (editing) "Done" else "Edit", tint) { editing = !editing }
                    Spacer(Modifier.width(8.dp))
                    PagePill("Open", tint, filled = true) { DuetApp.instance.apps.launch(app) }
                }
            }

            if (open != null) {
                NoteEditor(activity, open)
                return@Column
            }
            if (app == null) {
                EmptyChooser { ui.notesChoosing = true }
                return@Column
            }

            // The app's quick actions.
            if (shortcuts.isNotEmpty()) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(bottom = 14.dp)) {
                    shortcuts.forEach { (s, ic) ->
                        Row(
                            Modifier.clip(RoundedCornerShape(50)).background(tint.copy(alpha = 0.16f))
                                .border(1.dp, tint.copy(alpha = 0.35f), RoundedCornerShape(50))
                                .clickable {
                                    val la = ctx.getSystemService(LauncherApps::class.java)
                                    runCatching { la.startShortcut(s, null, ScreenCoverage.launchOptions(ScreenCoverage.tapTarget())) }
                                }
                                .padding(start = 8.dp, end = 14.dp, top = 7.dp, bottom = 7.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            if (ic != null) Image(ic, null, Modifier.size(20.dp)) else Box(Modifier.size(8.dp).clip(CircleShape).background(tint))
                            Spacer(Modifier.width(8.dp))
                            Text((s.shortLabel ?: s.longLabel ?: "").toString(), color = Color.White, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
            }

            // The app's widgets: its notes, lists, recent chats.
            val widgets = prefs.notesWidgets
            Column(Modifier.weight(1f).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                widgets.forEach { entry ->
                    key(entry.id) {
                        Box(Modifier.fillMaxWidth().height(entry.heightDp.dp).clip(RoundedCornerShape(20.dp))) {
                            HostedWidget(activity, entry.id, Modifier.fillMaxSize())
                            if (editing) Row(
                                Modifier.align(Alignment.TopEnd).padding(8.dp),
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                PagePill("Shorter", tint) { activity.resizeNotesWidget(entry.id, -60) }
                                PagePill("Taller", tint) { activity.resizeNotesWidget(entry.id, 60) }
                                PagePill("Remove", Color(0xFFFF8A80)) { activity.removeWidget(entry.id) }
                            }
                        }
                    }
                }
                if (widgets.isEmpty() || editing) {
                    Box(
                        Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp))
                            .border(1.5.dp, Color.White.copy(alpha = 0.22f), RoundedCornerShape(20.dp))
                            .clickable { ui.notesAdding = true }.padding(22.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Text("+  Add from ${app.label}", color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.Medium)
                            if (widgets.isEmpty()) Text(
                                "Its widgets show your notes, lists or recent chats right here.",
                                color = Color.White.copy(alpha = 0.6f), fontSize = 13.sp, modifier = Modifier.padding(top = 4.dp),
                            )
                        }
                    }
                }
                // Duet Notes: what you've shared here or copied in Claude.
                Row(Modifier.fillMaxWidth().padding(top = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("Duet Notes", style = OnWallpaper, fontSize = 18.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                    NotePill("+ New", tint, filled = true) { ui.editingNote = NotesStore.newBlank().id }
                }
                val notes = NotesStore.notes
                if (notes.isEmpty()) Text(
                    "Share text to \"Duet Notes\", or copy a reply in Claude and come back home, and it lands here.",
                    color = Color.White.copy(alpha = 0.6f), fontSize = 13.sp,
                )
                notes.forEach { n -> key("note-${n.id}") { NoteCard(n) { ui.editingNote = n.id } } }
                Spacer(Modifier.height(24.dp))
            }
        }
    }

}

@Composable
private fun EmptyChooser(onChoose: () -> Unit) {
    Column(Modifier.fillMaxWidth().padding(top = 24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Text("Your notes, one swipe from home", style = OnWallpaper, fontSize = 18.sp, fontWeight = FontWeight.Medium)
        Text(
            "Pick a notes or AI app (Keep, OneNote, Notion, Gemini, ChatGPT…). Duet shows its widgets and quick actions on this page.",
            color = Color.White.copy(alpha = 0.65f), fontSize = 14.sp, modifier = Modifier.padding(top = 6.dp, bottom = 16.dp).widthIn(max = 420.dp),
        )
        PagePill("Choose an app", accent, filled = true, onClick = onChoose)
    }
}

@Composable
private fun PagePill(label: String, tint: Color, filled: Boolean = false, onClick: () -> Unit) {
    Text(
        label, color = if (filled) Color(0xFF101216) else Color.White, fontSize = 13.sp, fontWeight = FontWeight.Medium,
        modifier = Modifier.clip(RoundedCornerShape(50))
            .background(if (filled) tint else Color.Black.copy(alpha = 0.45f))
            .border(1.dp, if (filled) Color.Transparent else tint.copy(alpha = 0.5f), RoundedCornerShape(50))
            .clickable(onClick = onClick).padding(horizontal = 14.dp, vertical = 7.dp),
    )
}

/** The notes page's dialogs, drawn at the launcher's root. */
@Composable
fun NotesDialogs(activity: MainActivity) {
    val ui = activity.ui
    val ctx = LocalContext.current
    if (ui.notesChoosing) NotesAppPicker(
        onDismiss = { ui.notesChoosing = false },
        onPicked = { ui.notesAdding = NotesPage.providers(ctx, it).isNotEmpty() },
    )
    val pkg = DuetApp.instance.prefs.notesApp
    if (ui.notesAdding && pkg.isNotEmpty()) NotesWidgetPicker(activity, pkg, NotesPage.appLabel(ctx, pkg)) { ui.notesAdding = false }
}

/** Choose the app the notes page pulls from. Also used from Settings. */
@Composable
fun NotesAppPicker(onDismiss: () -> Unit, onPicked: (String) -> Unit = {}) {
    val ctx = LocalContext.current
    val prefs = DuetApp.instance.prefs
    val choices by produceState(emptyList<NotesPage.Choice>()) { value = withContext(Dispatchers.IO) { NotesPage.choices(ctx) } }
    AlertDialog(
        onDismissRequest = onDismiss,
        confirmButton = { TextButton(onClick = onDismiss) { Text("Close") } },
        title = { Text("Notes app") },
        text = {
            LazyColumn {
                item {
                    Text("The notes page shows this app's widgets and quick actions.", fontSize = 13.sp,
                        color = Color.White.copy(alpha = 0.6f), modifier = Modifier.padding(bottom = 8.dp))
                }
                item(key = "duet") {
                    Row(
                        Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).clickable {
                            if (prefs.notesApp.isNotEmpty()) {
                                (ctx as? MainActivity)?.let { a -> prefs.notesWidgets.forEach { a.removeWidget(it.id) } }
                                    ?: run { prefs.notesWidgets = emptyList() }
                                prefs.notesApp = ""
                            }
                            onDismiss()
                        }.padding(vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Box(Modifier.size(32.dp).clip(RoundedCornerShape(9.dp)).background(accent), contentAlignment = Alignment.Center) {
                            Text("✎", color = Color(0xFF101216), fontSize = 17.sp)
                        }
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f)) {
                            Text("Duet Notes", fontWeight = if (prefs.notesApp.isEmpty()) FontWeight.SemiBold else FontWeight.Normal)
                            Text("Built in. Saves what you share, and copies from Claude", fontSize = 12.sp, color = Color.White.copy(alpha = 0.55f))
                        }
                        if (prefs.notesApp.isEmpty()) Text("✓", color = accent, fontSize = 18.sp)
                    }
                }
                items(choices, key = { it.pkg }) { c ->
                    val app = remember(c.pkg) { DuetApp.instance.apps.all.firstOrNull { it.component.packageName == c.pkg } }
                    Row(
                        Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).clickable {
                            if (prefs.notesApp != c.pkg) {
                                // Widgets from the previous app don't belong any more.
                                (ctx as? MainActivity)?.let { a -> prefs.notesWidgets.forEach { a.removeWidget(it.id) } }
                                    ?: run { prefs.notesWidgets = emptyList() }
                                prefs.notesApp = c.pkg
                            }
                            onDismiss(); onPicked(c.pkg)
                        }.padding(vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        if (app != null) AppIcon(app, 32) else Spacer(Modifier.size(32.dp))
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f)) {
                            Text(c.label, fontWeight = if (prefs.notesApp == c.pkg) FontWeight.SemiBold else FontWeight.Normal)
                            Text(if (c.widgets > 0) "${c.widgets} widget${if (c.widgets == 1) "" else "s"}" else "Quick actions only",
                                fontSize = 12.sp, color = Color.White.copy(alpha = 0.55f))
                        }
                        if (prefs.notesApp == c.pkg) Text("✓", color = accent, fontSize = 18.sp)
                    }
                }
            }
        },
    )
}

/** The chosen app's widgets, to add one to the notes page. */
@Composable
private fun NotesWidgetPicker(activity: MainActivity, pkg: String, label: String, onDismiss: () -> Unit) {
    val ctx = LocalContext.current
    val providers = remember(pkg) { NotesPage.providers(ctx, pkg) }
    AlertDialog(
        onDismissRequest = onDismiss,
        confirmButton = { TextButton(onClick = onDismiss) { Text("Close") } },
        title = { Text("Add from $label") },
        text = {
            if (providers.isEmpty()) Text("$label doesn't offer widgets. Its quick actions still show on the notes page.",
                fontSize = 14.sp, color = Color.White.copy(alpha = 0.7f))
            else LazyColumn {
                items(providers, key = { it.provider.flattenToString() + it.profile.hashCode() }) { info ->
                    Column(
                        Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp))
                            .clickable { onDismiss(); activity.addWidget(info, forNotes = true) }
                            .padding(vertical = 10.dp, horizontal = 4.dp)
                    ) {
                        Text(info.loadLabel(ctx.packageManager))
                        info.loadDescription(ctx)?.let { Text(it.toString(), fontSize = 12.sp, color = Color.White.copy(alpha = 0.6f)) }
                    }
                }
            }
        },
    )
}
