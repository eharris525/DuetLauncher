@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package dev.duet.launcher

import android.content.Intent
import android.graphics.Typeface
import android.net.Uri
import android.os.Bundle
import androidx.compose.ui.graphics.asImageBitmap
import kotlinx.coroutines.launch
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.foundation.layout.height
import androidx.compose.ui.graphics.Brush
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.lazy.LazyRow
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.ui.text.font.FontFamily
import java.io.File
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.toArgb
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Card
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

class SettingsActivity : ComponentActivity() {
    /** Font file picker: copies the chosen file into app storage and switches to it. */
    private val pickFont = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) importFont(uri)
    }

    fun chooseFontFile() = runCatching {
        pickFont.launch(arrayOf("font/*", "application/x-font-ttf", "application/x-font-otf", "application/vnd.ms-opentype", "application/octet-stream"))
    }

    private fun importFont(uri: Uri) {
        val prefs = DuetApp.instance.prefs
        val tmp = File(filesDir, "custom_font.tmp")
        val ok = runCatching {
            contentResolver.openInputStream(uri)!!.use { input -> tmp.outputStream().use { input.copyTo(it) } }
            Typeface.createFromFile(tmp) // throws if it isn't a usable font
            // createFromFile returns DEFAULT instead of throwing on some versions; check the file looks like a font.
            val magic = tmp.inputStream().use { s -> ByteArray(4).also { s.read(it) } }
            val known = listOf(byteArrayOf(0, 1, 0, 0), "OTTO".toByteArray(), "true".toByteArray(), "ttcf".toByteArray())
            require(known.any { it.contentEquals(magic) })
        }.isSuccess
        if (ok) {
            tmp.renameTo(FontChoice.customFontFile(this))
            prefs.customFontVersion++
            prefs.font = FontChoice.CUSTOM
        } else {
            tmp.delete()
            Toast.makeText(this, "That file isn't a TTF or OTF font", Toast.LENGTH_LONG).show()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        setContent { DuetTheme { SettingsScreen(this) } }
    }
}

@Composable
private fun SettingsScreen(activity: SettingsActivity) {
    val prefs = DuetApp.instance.prefs
    val repo = DuetApp.instance.apps
    val ctx = LocalContext.current
    val mode = rememberScreenMode(activity)
    var packDialog by remember { mutableStateOf(false) }
    var hiddenDialog by remember { mutableStateOf(false) }
    var fontDialog by remember { mutableStateOf(false) }
    var glanceDialog by remember { mutableStateOf(false) }
    var glanceAccess by remember { mutableStateOf(GlanceMirrorService.hasAccess(ctx)) }
    LifecycleResumeEffect(Unit) {
        glanceAccess = GlanceMirrorService.hasAccess(ctx)
        onPauseOrDispose { }
    }
    /** Which gesture's action is being chosen: "tap" or "swipe" (null = no dialog). */
    var actionDialog by remember { mutableStateOf<String?>(null) }
    var appPickerFor by remember { mutableStateOf<String?>(null) }
    var aiDialog by remember { mutableStateOf(false) }
    var styleDialog by remember { mutableStateOf(false) }
    var notesDialog by remember { mutableStateOf(false) }
    var autoSaveDialog by remember { mutableStateOf(false) }
    var iconStyleDialog by remember { mutableStateOf(false) }
    var settingWallpaper by remember { mutableStateOf<DuetWallpaper?>(null) }
    val scope = rememberCoroutineScope()
    fun setWallpaper(wp: DuetWallpaper) {
        if (settingWallpaper != null) return
        settingWallpaper = wp
        scope.launch {
            val ok = withContext(Dispatchers.Default) { DuetWallpaper.apply(ctx, wp) }
            settingWallpaper = null
            android.widget.Toast.makeText(ctx, if (ok) "Wallpaper set: ${wp.title}" else "Couldn't set the wallpaper", android.widget.Toast.LENGTH_SHORT).show()
        }
    }
    val packs by produceState(emptyList<IconPack.Info>()) { value = withContext(Dispatchers.IO) { IconPack.installed(ctx) } }
    val packLabel = packs.firstOrNull { it.pkg == prefs.iconPack }?.label
        ?: if (prefs.iconPack.isEmpty()) "System icons" else prefs.iconPack

    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        LazyColumn(
            Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing).padding(horizontal = 20.dp),
        ) {
            item {
                Text("Duet Launcher", style = MaterialTheme.typography.headlineMedium, modifier = Modifier.padding(top = 24.dp, bottom = 12.dp))
                Card(Modifier.fillMaxWidth(), shape = RoundedCornerShape(16.dp)) {
                    Column(Modifier.padding(16.dp)) {
                        Text("Detected display", fontSize = 13.sp, color = Color.White.copy(alpha = 0.6f))
                        Text(mode.describe(), fontWeight = FontWeight.Medium)
                    }
                }
                ActionRow("Setup guide", "The settings Duet needs, including desktop mode on an external display") {
                    ctx.startActivity(Intent(ctx, SetupActivity::class.java))
                }
            }
            item {
                ActionRow("Set as default home app", "Opens Android's default-apps settings") {
                    runCatching { ctx.startActivity(Intent(Settings.ACTION_HOME_SETTINGS)) }
                }
            }

            item { Section("Icons") }
            item { ActionRow("Icon pack", packLabel) { packDialog = true } }
            item { ActionRow("Icon style", prefs.iconStyle.title + " · " + prefs.iconStyle.summary) { iconStyleDialog = true } }
            item { SwitchRow("Show icons", prefs.showIcons) { prefs.showIcons = it } }
            item { SliderRow("Icon size", prefs.iconSizeDp, 24..64, "dp") { prefs.iconSizeDp = it } }
            item { SliderRow("Label size", prefs.labelSizeSp, 14..34, "sp") { prefs.labelSizeSp = it } }

            item { Section("Theme") }
            item {
                LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp), contentPadding = PaddingValues(vertical = 4.dp)) {
                    items(ThemePreset.entries) { t -> ThemeCard(t, t.isCurrent(prefs)) { t.apply(prefs) } }
                }
            }
            item {
                val current = ThemePreset.entries.firstOrNull { it.isCurrent(prefs) }
                val match = current?.let { DuetWallpaper.forTheme(it) }
                if (match != null) ActionRow("Use the matching wallpaper", if (settingWallpaper == match) "Setting ${match.title}…" else "Sets \"${match.title}\" as your wallpaper") {
                    setWallpaper(match)
                }
            }
            item {
                Text("Wallpapers", modifier = Modifier.padding(top = 12.dp, bottom = 8.dp))
                LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp), contentPadding = PaddingValues(vertical = 4.dp)) {
                    items(DuetWallpaper.entries) { wp -> WallpaperCard(wp, busy = settingWallpaper == wp) { setWallpaper(wp) } }
                }
                Text("Drawn to fit both screens. Tap one to set it for the home and lock screens.", fontSize = 13.sp, color = Color.White.copy(alpha = 0.6f), modifier = Modifier.padding(top = 4.dp))
            }
            item { ActionRow("Panel style", prefs.surfaceStyle.title) { styleDialog = true } }
            item {
                Text("Accent colour · ${prefs.accent.title}", modifier = Modifier.padding(top = 12.dp, bottom = 8.dp))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    AccentColor.entries.forEach { a ->
                        Box(
                            Modifier.size(36.dp).clip(CircleShape).background(a.color)
                                .border(if (prefs.accent == a) 3.dp else 0.dp, Color.White, CircleShape)
                                .clickable { prefs.accent = a }
                        )
                    }
                }
            }
            item { SliderRow("Dim wallpaper", prefs.wallpaperDim, 0..60, "%") { prefs.wallpaperDim = it } }

            item { Section("Font") }
            item { ActionRow("Font", prefs.font.title) { fontDialog = true } }

            item { Section("Layout") }
            item { SwitchRow("Alphabet bar on the right", prefs.railOnRight) { prefs.railOnRight = it } }
            item { SwitchRow("Slide on either side", prefs.railBothSides, "Drag along the other edge too; the bar itself only shows on one side") { prefs.railBothSides = it } }
            item { SwitchRow("Compact alphabet bar", prefs.compactRail, "Bottom half of the screen, for one-handed use") { prefs.compactRail = it } }
            item { SwitchRow("Widgets page in single-screen mode", prefs.widgetsInSingle, "Swipe right from home for your widgets. Off: no widgets on one screen, and notes are one swipe away") { prefs.widgetsInSingle = it } }
            item { Text("When spanned across both screens", fontSize = 14.sp, color = Color.White.copy(alpha = 0.6f), modifier = Modifier.padding(top = 12.dp)) }
            items(DualLayout.entries) { layout ->
                Row(
                    Modifier.fillMaxWidth().clickable { prefs.dualLayout = layout }.padding(vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    RadioButton(selected = prefs.dualLayout == layout, onClick = { prefs.dualLayout = layout })
                    Column(Modifier.padding(start = 8.dp)) {
                        Text(layout.title)
                        Text(layout.summary, fontSize = 13.sp, color = Color.White.copy(alpha = 0.6f))
                    }
                }
            }
            item { SwitchRow("Swap screens", prefs.swapScreens, "Put the home pane on the right (or bottom) screen") { prefs.swapScreens = it } }

            item { Section("Apps on one screen") }
            item {
                SwitchRow(
                    "Move to the free screen",
                    prefs.followUncoveredScreen,
                    "When an app opens on one screen, switch to the single-screen layout on the other",
                ) { prefs.followUncoveredScreen = it }
            }
            item {
                SwitchRow(
                    "Swipe an app to pick its screen",
                    prefs.swipeToPickScreen,
                    "Swipe an app left or right to open it on the left or right screen. A tap opens it as usual.",
                ) { prefs.swipeToPickScreen = it }
            }
            item {
                ActionRow(
                    "Detection: " + if (ScreenCoverage.serviceConnected) "precise" else "basic",
                    if (ScreenCoverage.serviceConnected) "Duet screen detection is on. It sees apps opened from anywhere."
                    else "Works for apps you open from the launcher. Tap to turn on \"Duet screen detection\" in Accessibility " +
                        "to also catch apps opened from notifications or recents, or moved between screens.",
                ) { runCatching { ctx.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) } }
            }

            item { Section("Desktop mode (experimental)") }
            item {
                SwitchRow(
                    "Desktop on an external display",
                    prefs.desktopMode,
                    "Plug in a monitor or TV to get a desktop with a taskbar there, and use the Duo as its touchpad. " +
                        "Needs Duet screen detection.",
                ) { prefs.desktopMode = it; DesktopMode.refresh(autoOpen = it) }
            }
            if (prefs.desktopMode) {
                item { SliderRow("Pointer speed", prefs.touchpadSpeed, 1..10, "") { prefs.touchpadSpeed = it } }
                item {
                    ActionRow(
                        "Open the touchpad",
                        if (DesktopMode.active) "An external display is connected" else "No external display connected right now",
                    ) { DesktopMode.openTouchpad() }
                }
            }

            item { Section("Glance Bar") }
            item {
                SwitchRow(
                    "Show more apps on the Glance Bar",
                    prefs.glanceMirror,
                    "While the Duo is closed, apps you pick light up on the Glance Bar like texts do. " +
                        "Press the power button with the Duo closed to see them.",
                ) {
                    prefs.glanceMirror = it
                    if (!it) GlanceMirrorService.clearNow()
                }
            }
            if (prefs.glanceMirror && !glanceAccess) item {
                ActionRow("Allow notification access", "Needed to see which apps have notifications. Turn on \"Duet Glance Bar\".") {
                    runCatching { ctx.startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)) }
                }
            }
            if (prefs.glanceMirror) item {
                val n = prefs.glanceApps.size
                ActionRow("Apps and colours", if (n == 0) "None chosen yet" else "$n app${if (n == 1) "" else "s"}") { glanceDialog = true }
            }
            item {
                ActionRow("Built-in Glance Bar settings", "Settings → Surface Duo features → Glance Bar: calls, texts, battery and volume") {
                    runCatching { ctx.startActivity(Intent(Settings.ACTION_SETTINGS)) }
                }
            }

            item { Section("Duet action button") }
            item { SwitchRow("Show the button", prefs.actionButton, "Round button in the bottom-right corner") { prefs.actionButton = it } }
            item { ActionRow("Tap", prefs.tapAction.describe(prefs.tapApp)) { actionDialog = "tap" } }
            item { ActionRow("Swipe up", prefs.swipeAction.describe(prefs.swipeApp)) { actionDialog = "swipe" } }

            item { Section("AI button") }
            item { SwitchRow("Show the AI button", prefs.aiButton, "On the clock. Tap it to start a voice chat") { prefs.aiButton = it } }
            if (prefs.aiButton) item { ActionRow("AI app", Assistant.labelOf(ctx, prefs.aiApp)) { aiDialog = true } }

            item { Section("Notes page") }
            item { SwitchRow("Show the notes page", prefs.notesPage, if (prefs.notesPage) "Swipe right from home for your notes (on one screen, after the widgets page). Turn off to remove it" else "Off: swiping right won't open notes") { prefs.notesPage = it } }
            if (prefs.notesPage) item { ActionRow("Notes app", NotesPage.appLabel(ctx, prefs.notesApp)) { notesDialog = true } }
            item { SwitchRow("Save copies from Claude", prefs.autoSaveCopies, "Copy a reply in Claude, come back home, and it's saved to Duet Notes") { prefs.autoSaveCopies = it } }
            if (prefs.autoSaveCopies) item {
                ActionRow("Save copies from", prefs.autoSaveApps.joinToString { NotesPage.appLabel(ctx, it) }.ifEmpty { "No apps" }) { autoSaveDialog = true }
            }

            item { Section("Widgets") }
            item {
                Text(
                    "Long-press the clock on the home screen and choose Add widget or Edit widgets. " +
                        "In edit mode you can reorder, resize (− / +) and remove widgets.",
                    fontSize = 14.sp, color = Color.White.copy(alpha = 0.75f),
                )
            }

            item { Section("Apps") }
            item { ActionRow("Hidden apps", "${prefs.hidden.size} hidden") { hiddenDialog = true } }
            item { Spacer(Modifier.heightIn(min = 48.dp)) }
        }
    }

    if (packDialog) {
        AlertDialog(
            onDismissRequest = { packDialog = false },
            confirmButton = { TextButton(onClick = { packDialog = false }) { Text("Close") } },
            title = { Text("Icon pack") },
            text = {
                LazyColumn {
                    item { PackChoice("System icons", prefs.iconPack.isEmpty()) { prefs.iconPack = ""; packDialog = false } }
                    items(packs) { p -> PackChoice(p.label, prefs.iconPack == p.pkg) { prefs.iconPack = p.pkg; packDialog = false } }
                    if (packs.isEmpty()) item {
                        Text(
                            "No icon packs installed. Any pack built for Nova, ADW or Apex launchers will show up here.",
                            fontSize = 13.sp, color = Color.White.copy(alpha = 0.6f), modifier = Modifier.padding(top = 8.dp),
                        )
                    }
                }
            },
        )
    }

    if (glanceDialog) {
        val apps = remember(repo.all) { repo.all.distinctBy { it.component.packageName } }
        AlertDialog(
            onDismissRequest = { glanceDialog = false },
            confirmButton = { TextButton(onClick = { glanceDialog = false }) { Text("Done") } },
            title = { Text("Glance Bar apps") },
            text = {
                Column {
                    Text(
                        "Tick an app to show it on the Glance Bar. Tap its dot to change the colour " +
                            "(the first option uses the app's own colour). Calls, texts and Teams already show.",
                        fontSize = 13.sp, color = Color.White.copy(alpha = 0.6f), modifier = Modifier.padding(bottom = 8.dp),
                    )
                    LazyColumn {
                        items(apps, key = { it.component.packageName }) { app ->
                            val pkg = app.component.packageName
                            val on = pkg in prefs.glanceApps
                            val color = prefs.glanceColorFor(pkg)
                            Row(
                                Modifier.fillMaxWidth().clickable { prefs.setGlanceApp(pkg, !on) }.padding(vertical = 4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Checkbox(checked = on, onCheckedChange = null)
                                Spacer(Modifier.width(8.dp))
                                AppIcon(app, 28)
                                Spacer(Modifier.width(12.dp))
                                Text(app.label, modifier = Modifier.weight(1f))
                                if (on) {
                                    val choices = listOf<Int?>(null) + AccentColor.entries.map { it.color.toArgb() }
                                    Box(
                                        Modifier.size(28.dp).clip(CircleShape)
                                            .background(color?.let { Color(it) } ?: Color.Transparent)
                                            .border(2.dp, Color.White.copy(alpha = if (color == null) 0.7f else 0.3f), CircleShape)
                                            .clickable {
                                                val next = choices[(choices.indexOf(color) + 1) % choices.size]
                                                prefs.setGlanceApp(pkg, true, next)
                                            },
                                        contentAlignment = Alignment.Center,
                                    ) { if (color == null) Text("A", fontSize = 12.sp) }
                                }
                            }
                        }
                    }
                }
            },
        )
    }

    if (fontDialog) {
        AlertDialog(
            onDismissRequest = { fontDialog = false },
            confirmButton = { TextButton(onClick = { fontDialog = false }) { Text("Close") } },
            title = { Text("Font") },
            text = {
                LazyColumn {
                    items(FontChoice.entries) { choice ->
                        val family: FontFamily? = remember(choice, prefs.customFontVersion) { choice.family(ctx) }
                        val label = if (choice == FontChoice.CUSTOM && family != null) "Custom font file (tap to replace)" else choice.title
                        Row(
                            Modifier.fillMaxWidth().clickable {
                                fontDialog = false
                                if (choice == FontChoice.CUSTOM) activity.chooseFontFile() else prefs.font = choice
                            }.padding(vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            RadioButton(selected = prefs.font == choice, onClick = null)
                            Text(label, fontFamily = family ?: FontFamily.Default, fontSize = 18.sp, modifier = Modifier.padding(start = 12.dp))
                        }
                    }
                }
            },
        )
    }

    actionDialog?.let { gesture ->
        val current = if (gesture == "tap") prefs.tapAction else prefs.swipeAction
        AlertDialog(
            onDismissRequest = { actionDialog = null },
            confirmButton = { TextButton(onClick = { actionDialog = null }) { Text("Close") } },
            title = { Text(if (gesture == "tap") "On tap" else "On swipe up") },
            text = {
                LazyColumn {
                    items(DuetAction.entries) { action ->
                        PackChoice(action.title, current == action) {
                            if (gesture == "tap") prefs.tapAction = action else prefs.swipeAction = action
                            actionDialog = null
                            if (action == DuetAction.LAUNCH_APP) appPickerFor = gesture
                        }
                    }
                }
            },
        )
    }

    appPickerFor?.let { gesture ->
        AlertDialog(
            onDismissRequest = { appPickerFor = null },
            confirmButton = { TextButton(onClick = { appPickerFor = null }) { Text("Cancel") } },
            title = { Text("Choose an app") },
            text = {
                LazyColumn {
                    items(repo.all, key = { it.key }) { app ->
                        Row(
                            Modifier.fillMaxWidth().clickable {
                                if (gesture == "tap") prefs.tapApp = app.key else prefs.swipeApp = app.key
                                appPickerFor = null
                            }.padding(vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            AppIcon(app, 28)
                            Spacer(Modifier.width(12.dp))
                            Text(app.label)
                        }
                    }
                }
            },
        )
    }

    if (iconStyleDialog) {
        val sample = remember { repo.all.filter { it.key in prefs.favorites }.take(4).ifEmpty { repo.all.take(4) } }
        AlertDialog(
            onDismissRequest = { iconStyleDialog = false },
            confirmButton = { TextButton(onClick = { iconStyleDialog = false }) { Text("Close") } },
            title = { Text("Icon style") },
            text = {
                LazyColumn {
                    item {
                        Text("Generated from each app's own icon (or your icon pack's). Picking a theme sets its matching style.",
                            fontSize = 13.sp, color = Color.White.copy(alpha = 0.6f), modifier = Modifier.padding(bottom = 8.dp))
                    }
                    items(IconStyle.entries) { st ->
                        Row(
                            Modifier.fillMaxWidth().clickable { prefs.iconStyle = st }.padding(vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            RadioButton(selected = prefs.iconStyle == st, onClick = null)
                            Column(Modifier.padding(start = 12.dp).weight(1f)) {
                                Text(st.title)
                                Row(Modifier.padding(top = 4.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    sample.forEach { a -> StyledIcon(a, st, 30) }
                                }
                            }
                        }
                    }
                }
            },
        )
    }

    if (styleDialog) {
        AlertDialog(
            onDismissRequest = { styleDialog = false },
            confirmButton = { TextButton(onClick = { styleDialog = false }) { Text("Close") } },
            title = { Text("Panel style") },
            text = {
                LazyColumn {
                    items(SurfaceStyle.entries) { style ->
                        Row(
                            Modifier.fillMaxWidth().clickable { prefs.surfaceStyle = style }.padding(vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            RadioButton(selected = prefs.surfaceStyle == style, onClick = null)
                            Column(Modifier.padding(start = 12.dp)) {
                                Text(style.title)
                                Text(style.summary, fontSize = 13.sp, color = Color.White.copy(alpha = 0.6f))
                            }
                        }
                    }
                }
            },
        )
    }

    if (notesDialog) NotesAppPicker(onDismiss = { notesDialog = false })

    if (autoSaveDialog) {
        val apps = remember(repo.all) { repo.all.distinctBy { it.component.packageName }.sortedByDescending { it.component.packageName in prefs.autoSaveApps } }
        AlertDialog(
            onDismissRequest = { autoSaveDialog = false },
            confirmButton = { TextButton(onClick = { autoSaveDialog = false }) { Text("Done") } },
            title = { Text("Save copies from") },
            text = {
                LazyColumn {
                    item {
                        Text("Text you copy in these apps is saved to Duet Notes when you return to the home screen.",
                            fontSize = 13.sp, color = Color.White.copy(alpha = 0.6f), modifier = Modifier.padding(bottom = 8.dp))
                    }
                    items(apps, key = { it.key }) { app ->
                        val pkg = app.component.packageName
                        val on = pkg in prefs.autoSaveApps
                        Row(
                            Modifier.fillMaxWidth().clickable { prefs.autoSaveApps = if (on) prefs.autoSaveApps - pkg else prefs.autoSaveApps + pkg }.padding(vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Checkbox(checked = on, onCheckedChange = null)
                            Spacer(Modifier.width(8.dp))
                            AppIcon(app, 28)
                            Spacer(Modifier.width(12.dp))
                            Text(app.label)
                        }
                    }
                }
            },
        )
    }

    if (aiDialog) {
        val choices = remember { Assistant.installed(ctx) }
        AlertDialog(
            onDismissRequest = { aiDialog = false },
            confirmButton = { TextButton(onClick = { aiDialog = false }) { Text("Close") } },
            title = { Text("AI app") },
            text = {
                LazyColumn {
                    item {
                        Text(
                            "The AI button opens this app's voice chat when it has one, and otherwise opens the app.",
                            fontSize = 13.sp, color = Color.White.copy(alpha = 0.6f), modifier = Modifier.padding(bottom = 8.dp),
                        )
                    }
                    item { PackChoice("Default assistant (the phone's)", prefs.aiApp.isEmpty()) { prefs.aiApp = ""; aiDialog = false } }
                    items(choices, key = { it.pkg }) { c -> PackChoice(c.label, prefs.aiApp == c.pkg) { prefs.aiApp = c.pkg; aiDialog = false } }
                    if (choices.isEmpty()) item {
                        Text("No AI apps found. Install ChatGPT, Gemini, Claude, Copilot or another one, then come back.",
                            fontSize = 13.sp, color = Color.White.copy(alpha = 0.6f), modifier = Modifier.padding(top = 8.dp))
                    }
                }
            },
        )
    }

    if (hiddenDialog) {
        AlertDialog(
            onDismissRequest = { hiddenDialog = false },
            confirmButton = { TextButton(onClick = { hiddenDialog = false }) { Text("Done") } },
            title = { Text("Hidden apps") },
            text = {
                LazyColumn {
                    items(repo.all, key = { it.key }) { app ->
                        val hidden = app.key in prefs.hidden
                        Row(
                            Modifier.fillMaxWidth().clickable {
                                prefs.hidden = if (hidden) prefs.hidden - app.key else prefs.hidden + app.key
                            }.padding(vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Checkbox(checked = hidden, onCheckedChange = null)
                            Spacer(Modifier.width(8.dp))
                            AppIcon(app, 28)
                            Spacer(Modifier.width(12.dp))
                            Text(app.label)
                        }
                    }
                }
            },
        )
    }
}

@Composable
private fun Section(title: String) {
    Text(
        title,
        color = MaterialTheme.colorScheme.primary,
        fontWeight = FontWeight.SemiBold,
        modifier = Modifier.padding(top = 28.dp, bottom = 4.dp),
    )
}

@Composable
private fun ActionRow(title: String, subtitle: String? = null, onClick: () -> Unit) {
    Column(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(vertical = 14.dp)) {
        Text(title)
        subtitle?.let { Text(it, fontSize = 13.sp, color = Color.White.copy(alpha = 0.6f)) }
    }
}

@Composable
private fun SwitchRow(title: String, checked: Boolean, subtitle: String? = null, onChange: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable { onChange(!checked) }.padding(vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(title)
            subtitle?.let { Text(it, fontSize = 13.sp, color = Color.White.copy(alpha = 0.6f)) }
        }
        Switch(checked = checked, onCheckedChange = onChange)
    }
}

@Composable
private fun SliderRow(title: String, value: Int, range: IntRange, unit: String, onChange: (Int) -> Unit) {
    Column(Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
        Text("$title · $value $unit")
        Slider(
            value = value.toFloat(),
            onValueChange = { onChange(it.roundToInt()) },
            valueRange = range.first.toFloat()..range.last.toFloat(),
            steps = range.last - range.first - 1,
        )
    }
}

@Composable
private fun PackChoice(label: String, selected: Boolean, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        RadioButton(selected = selected, onClick = onClick)
        Text(label, modifier = Modifier.padding(start = 8.dp))
    }
}

/** A theme preset: a small preview of its panel on a stand-in wallpaper, and its name. */
@Composable
private fun ThemeCard(t: ThemePreset, selected: Boolean, onClick: () -> Unit) {
    val prefs = DuetApp.instance.prefs
    Column(
        Modifier.width(112.dp).clip(RoundedCornerShape(16.dp))
            .border(if (selected) 2.dp else 1.dp, if (selected) t.accent.color else Color.White.copy(alpha = 0.12f), RoundedCornerShape(16.dp))
            .clickable(onClick = onClick).padding(8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(
            Modifier.fillMaxWidth().height(72.dp).clip(RoundedCornerShape(10.dp))
                .background(Brush.linearGradient(listOf(Color(0xFF3B5B8C), Color(0xFF8C4B6A), Color(0xFF2E6B5A))))
                .background(Color.Black.copy(alpha = t.dim / 100f)),
            contentAlignment = Alignment.Center,
        ) {
            // Preview the preset's panel style without changing the real one.
            val shape = RoundedCornerShape(50)
            Box(
                Modifier.size(width = 80.dp, height = 30.dp).then(previewPanel(t, shape)),
                contentAlignment = Alignment.Center,
            ) { Text("12:30", fontSize = 13.sp, color = Color.White, fontFamily = remember(t) { t.font.family(DuetApp.instance) }) }
            Box(Modifier.align(Alignment.BottomEnd).padding(6.dp).size(10.dp).clip(CircleShape).background(t.accent.color))
        }
        Spacer(Modifier.height(6.dp))
        Text(t.title, fontSize = 13.sp, fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal)
    }
}

private fun previewPanel(t: ThemePreset, shape: androidx.compose.ui.graphics.Shape): Modifier {
    val a = t.accent.color
    val m = Modifier.clip(shape)
    return when (t.style) {
        SurfaceStyle.LIQUID_GLASS -> m.background(Color.Black.copy(alpha = 0.2f)).background(Brush.verticalGradient(listOf(Color.White.copy(alpha = 0.35f), Color.White.copy(alpha = 0.06f)))).border(1.dp, Color.White.copy(alpha = 0.5f), shape)
        SurfaceStyle.FROSTED -> m.background(Color.White.copy(alpha = 0.2f)).border(1.dp, Color.White.copy(alpha = 0.25f), shape)
        SurfaceStyle.SOLID -> m.background(Color(0xFF1B1C20).copy(alpha = 0.92f))
        SurfaceStyle.OUTLINE -> m.border(1.dp, Color.White.copy(alpha = 0.6f), shape)
        SurfaceStyle.MINIMAL -> m
        SurfaceStyle.TINTED -> m.background(a.copy(alpha = 0.3f)).border(1.dp, a.copy(alpha = 0.5f), shape)
        SurfaceStyle.GRADIENT -> m.background(Brush.linearGradient(listOf(a.copy(alpha = 0.6f), Color(0xFF6A3FA0).copy(alpha = 0.45f))))
        SurfaceStyle.NEON -> m.background(Color(0xFF07090D).copy(alpha = 0.75f)).border(1.5.dp, a, shape)
        SurfaceStyle.AMOLED -> m.background(Color.Black)
        SurfaceStyle.RETRO -> m.background(RetroPanel).border(2.dp, RetroEdge, shape)
    }
}

/** A built-in wallpaper's thumbnail, drawn small in the background. */
@Composable
private fun WallpaperCard(wp: DuetWallpaper, busy: Boolean, onClick: () -> Unit) {
    val thumb by produceState<androidx.compose.ui.graphics.ImageBitmap?>(null, wp) {
        value = withContext(Dispatchers.Default) { wp.render(330, 228).asImageBitmap() }
    }
    Column(Modifier.width(132.dp).clip(RoundedCornerShape(14.dp)).clickable(onClick = onClick).padding(4.dp),
        horizontalAlignment = Alignment.CenterHorizontally) {
        Box(Modifier.fillMaxWidth().height(91.dp).clip(RoundedCornerShape(10.dp)).background(Color.White.copy(alpha = 0.05f)), contentAlignment = Alignment.Center) {
            thumb?.let { androidx.compose.foundation.Image(it, null, Modifier.fillMaxSize(), contentScale = androidx.compose.ui.layout.ContentScale.Crop) }
            if (busy) androidx.compose.material3.CircularProgressIndicator(Modifier.size(28.dp), strokeWidth = 3.dp)
        }
        Spacer(Modifier.height(6.dp))
        Text(wp.title, fontSize = 13.sp)
        Text(wp.theme.title + " theme", fontSize = 11.sp, color = Color.White.copy(alpha = 0.5f))
    }
}

/** [app]'s icon in [style], regardless of the current setting (for previews). */
@Composable
private fun StyledIcon(app: AppInfo, style: IconStyle, sizeDp: Int) {
    val repo = DuetApp.instance.apps
    val pack = DuetApp.instance.prefs.iconPack
    val px = with(androidx.compose.ui.platform.LocalDensity.current) { sizeDp.dp.roundToPx() }
    val bmp by produceState(repo.peekIcon(app, pack, px, style), app.key, style, px) {
        value = repo.peekIcon(app, pack, px, style) ?: repo.icon(app, pack, px, style)
    }
    Box(Modifier.size(sizeDp.dp)) { bmp?.let { androidx.compose.foundation.Image(it, null, Modifier.fillMaxSize()) } }
}
