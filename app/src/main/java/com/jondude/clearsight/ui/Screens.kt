package com.jondude.clearsight.ui

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.provider.Settings
import android.text.format.DateFormat
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.jondude.clearsight.BuildConfig
import com.jondude.clearsight.brain.Item
import com.jondude.clearsight.brain.Mode
import com.jondude.clearsight.brain.RuleKind
import com.jondude.clearsight.brain.Scorer
import com.jondude.clearsight.data.State
import com.jondude.clearsight.data.Store
import com.jondude.clearsight.link.LinkServer
import com.jondude.clearsight.link.Pairing
import com.jondude.clearsight.service.Listener
import com.jondude.clearsight.update.Updater
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.util.Date

private val Ink = Color(0xFF17212B)
private val Muted = Color(0xFF4F5B67)
private val Accent = Color(0xFF3D3A9E)
private val Ground = Color(0xFFF3F6F8)
private val Line = Color(0xFFD3DAE0)
private val Lens = Color(0xFF1F7A47)

private val colors = lightColorScheme(
    primary = Accent, onPrimary = Color.White, background = Ground, surface = Ground,
    onBackground = Ink, onSurface = Ink, onSurfaceVariant = Muted, outline = Line, secondaryContainer = Color(0xFFDCDBF4),
)

private enum class Tab(val label: String, val glyph: String) { TODAY("Today", "●"), MATTERS("What matters", "★"), SETUP("Setup", "▲") }

@Composable
fun ClearSightApp() {
    MaterialTheme(colorScheme = colors) {
        var tab by remember { mutableStateOf(Tab.TODAY) }
        val state by Store.state.collectAsState()
        // Re-read permissions, the clock and the link every couple of seconds.
        var tick by remember { mutableIntStateOf(0) }
        LaunchedEffect(Unit) { while (true) { delay(2000); tick++ } }
        Scaffold(
            containerColor = Ground,
            bottomBar = {
                NavigationBar(containerColor = Color.White) {
                    Tab.entries.forEach { t ->
                        NavigationBarItem(
                            selected = tab == t,
                            onClick = { tab = t },
                            icon = { Text(t.glyph, fontSize = 16.sp) },
                            label = { Text(t.label) },
                        )
                    }
                }
            },
        ) { pad ->
            Column(Modifier.fillMaxSize().padding(pad)) {
                UpdateBanner()
                PairBanner()
                when (tab) {
                    Tab.TODAY -> TodayScreen(state, tick)
                    Tab.MATTERS -> MattersScreen(state)
                    Tab.SETUP -> SetupScreen(state, tick)
                }
            }
        }
    }
}

@Composable
private fun UpdateBanner() {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val rel by Updater.available.collectAsState()
    val progress by Updater.progress.collectAsState()
    val r = rel ?: return
    Surface(color = Color(0xFFDCDBF4)) {
        Column(Modifier.fillMaxWidth().padding(16.dp, 12.dp)) {
            Text("Update ${r.tag} is ready", fontWeight = FontWeight.Bold)
            if (progress >= 0f) {
                LinearProgressIndicator(progress = { progress }, modifier = Modifier.fillMaxWidth().padding(top = 8.dp))
            } else {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 6.dp)) {
                    Button(onClick = { scope.launch { Updater.downloadAndInstall(ctx, r) } }) { Text("Update") }
                    TextButton(onClick = { Updater.later() }) { Text("Later") }
                }
            }
        }
    }
}

@Composable
private fun PairBanner() {
    val ctx = LocalContext.current
    val id by Pairing.waiting.collectAsState()
    val ask = id ?: return
    Surface(color = Color(0xFFE2F2E8)) {
        Column(Modifier.fillMaxWidth().padding(16.dp, 12.dp)) {
            Text("Your glasses want to connect", fontWeight = FontWeight.Bold)
            Text("Allow this only if you just opened ClearSight on your G2.", color = Muted, fontSize = 14.sp)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 6.dp)) {
                Button(onClick = { Pairing.answer(ctx, ask, true) }) { Text("Allow") }
                TextButton(onClick = { Pairing.answer(ctx, ask, false) }) { Text("Don't allow") }
            }
        }
    }
}

@Composable
private fun Heading(text: String, sub: String? = null) {
    Column(Modifier.padding(20.dp, 20.dp, 20.dp, 8.dp)) {
        Text(text, fontSize = 26.sp, fontWeight = FontWeight.Bold)
        if (sub != null) Text(sub, color = Muted, fontSize = 15.sp, modifier = Modifier.padding(top = 4.dp))
    }
}

@Composable
private fun Section(text: String) {
    Text(text, color = Muted, fontSize = 14.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(20.dp, 18.dp, 20.dp, 6.dp))
}

private fun clock(ctx: Context, t: Long) = DateFormat.getTimeFormat(ctx).format(Date(t))

// ---------- Today ----------

@Composable
private fun TodayScreen(state: State, tick: Int) {
    val ctx = LocalContext.current
    val now = remember(tick) { System.currentTimeMillis() }
    val today = state.items.filter { now - it.time < 24 * Scorer.HOUR }.reversed()
    val shown = today.count { it.shown }
    val held = today.count { !it.shown && !it.hidden }
    val mode = Store.mode(now)
    LazyColumn(contentPadding = PaddingValues(bottom = 24.dp)) {
        item {
            Heading("Today on your glasses", "$shown shown, $held held. Mode: ${mode.label}${if (state.manualMode == null) " (auto)" else ""}")
        }
        if (today.isEmpty()) item {
            Text(
                "Nothing yet. Once notification access is on (see Setup), each new notification lands here with what ClearSight decided and why.",
                color = Muted, modifier = Modifier.padding(20.dp),
            )
        }
        items(today, key = { it.id }) { ItemRow(it, clock(ctx, it.time)) }
    }
}

@Composable
private fun ItemRow(item: Item, time: String) {
    Column(Modifier.fillMaxWidth().padding(20.dp, 10.dp)) {
        HorizontalDivider(color = Line, modifier = Modifier.padding(bottom = 10.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(8.dp).clip(CircleShape).background(if (item.shown) Lens else Line))
            Spacer(Modifier.width(8.dp))
            val verb = when { item.hidden -> "Hidden"; item.shown -> "Shown"; else -> "Held" }
            Text("$time  $verb: ${item.title.ifBlank { item.appLabel }}", fontWeight = FontWeight.Bold, maxLines = 1)
        }
        if (item.text.isNotBlank()) Text(item.text, maxLines = 2, color = Ink, fontSize = 15.sp, modifier = Modifier.padding(top = 2.dp))
        Text(item.reason, color = Muted, fontSize = 13.sp, modifier = Modifier.padding(top = 2.dp))
        if (!item.hidden && !item.reason.startsWith("You said")) {
            OutlinedButton(
                onClick = { Store.correct(item.id, shouldShow = !item.shown) },
                modifier = Modifier.padding(top = 6.dp),
                contentPadding = PaddingValues(12.dp, 4.dp),
            ) { Text(if (item.shown) "Could have waited" else "Should have shown", fontSize = 14.sp) }
        }
    }
}

// ---------- What matters ----------

@Composable
private fun MattersScreen(state: State) {
    val suggestions = remember(state.brain, state.rules, state.dismissed) { Scorer.suggestions(state.brain, state.rules, state.dismissed) }
    val always = state.rules.filter { it.kind == RuleKind.ALWAYS }
    val others = state.rules.filter { it.kind != RuleKind.ALWAYS }
    var picking by remember { mutableStateOf(false) }
    LazyColumn(contentPadding = PaddingValues(bottom = 24.dp)) {
        item { Heading("What matters to you", "Rules you set always win over what ClearSight learns.") }
        item { Section("Always gets through, set by you") }
        if (always.isEmpty()) item { Text("No one yet. Add the people who should reach you even while driving.", color = Muted, modifier = Modifier.padding(horizontal = 20.dp)) }
        items(always, key = { it.id }) { r -> RuleRow(r.label, r.kind.verb) { Store.removeRule(r.id) } }
        item {
            OutlinedButton(onClick = { picking = true }, modifier = Modifier.padding(20.dp, 8.dp)) { Text("Add someone") }
        }
        item { Section("Learned, waiting for your OK") }
        if (suggestions.isEmpty()) item { Text("Nothing yet. After a few days of use, patterns show up here for you to keep or drop.", color = Muted, modifier = Modifier.padding(horizontal = 20.dp)) }
        items(suggestions, key = { "${it.kind}|${it.target}" }) { s ->
            Column(Modifier.fillMaxWidth().padding(20.dp, 8.dp)) {
                Text(s.text, fontWeight = FontWeight.Bold)
                Text(s.evidence, color = Muted, fontSize = 14.sp)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 6.dp)) {
                    Button(onClick = { Store.addRule(s.kind, s.target, s.label) }) { Text("Keep") }
                    OutlinedButton(onClick = { Store.dismissSuggestion(s.kind, s.target) }) { Text("Drop") }
                }
            }
        }
        item { Section("Your other rules") }
        if (others.isEmpty()) item { Text("None. Hold on anything on the glasses to add one.", color = Muted, modifier = Modifier.padding(horizontal = 20.dp)) }
        items(others, key = { it.id }) { r -> RuleRow(r.label, r.kind.verb) { Store.removeRule(r.id) } }
    }
    if (picking) PickSomeone(state) { picking = false }
}

@Composable
private fun RuleRow(label: String, verb: String, remove: () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(20.dp, 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(label, fontWeight = FontWeight.Bold)
            Text(verb, color = Muted, fontSize = 14.sp)
        }
        TextButton(onClick = remove) { Text("Remove") }
    }
}

/** Pick from the people and apps that reached this phone in the last two days. */
@Composable
private fun PickSomeone(state: State, close: () -> Unit) {
    val choices = remember(state.items) {
        state.items.reversed().flatMap { Scorer.labelsFor(it).entries }.distinctBy { it.key }
            .filter { e -> state.rules.none { it.target == e.key && it.kind == RuleKind.ALWAYS } }
            .take(30)
    }
    AlertDialog(
        onDismissRequest = close,
        confirmButton = { TextButton(onClick = close) { Text("Close") } },
        title = { Text("Who always gets through?") },
        text = {
            if (choices.isEmpty()) Text("No one has messaged since ClearSight started. Try again after a few notifications arrive.")
            else LazyColumn(Modifier.height(360.dp)) {
                items(choices, key = { it.key }) { e ->
                    TextButton(onClick = { Store.addRule(RuleKind.ALWAYS, e.key, e.value); close() }, modifier = Modifier.fillMaxWidth()) {
                        Text(e.value, modifier = Modifier.fillMaxWidth())
                    }
                }
            }
        },
    )
}

// ---------- Setup ----------

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SetupScreen(state: State, tick: Int) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val now = remember(tick) { System.currentTimeMillis() }
    val access = remember(tick) { Listener.hasAccess(ctx) }
    val calendar = remember(tick) { ctx.checkSelfPermission(Manifest.permission.READ_CALENDAR) == PackageManager.PERMISSION_GRANTED }
    val alerts = remember(tick) {
        Build.VERSION.SDK_INT < 33 || ctx.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
    }
    val askCalendar = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { }
    val askAlerts = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { }
    val status by Updater.status.collectAsState()
    val seen = state.glassesSeenAt
    val linked = state.tokens.isNotEmpty()

    LazyColumn(contentPadding = PaddingValues(bottom = 24.dp)) {
        item { Heading("Setup", "Everything stays on this phone.") }
        item {
            Step("Read notifications", if (access) "On" else "Needed so ClearSight can see what arrives.", access) {
                ctx.startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            }
        }
        item {
            Step("Calendar", if (calendar) "On" else "Shows what's next and quiets things in meetings.", calendar) {
                askCalendar.launch(Manifest.permission.READ_CALENDAR)
            }
        }
        if (Build.VERSION.SDK_INT >= 33) item {
            Step("Pairing prompts", if (alerts) "On" else "Lets the phone ask before your glasses connect.", alerts) {
                askAlerts.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        }
        item {
            val text = when {
                !LinkServer.running -> "The link isn't running. Turn on Read notifications, then reopen ClearSight."
                !linked -> "Not paired yet. Open ClearSight on the glasses (steps below) and allow it here."
                now - seen < 90_000 -> "Connected. Last update ${((now - seen) / 1000).coerceAtLeast(0)}s ago."
                seen > 0 -> "Paired. Last seen at ${clock(ctx, seen)}."
                else -> "Paired. Waiting for the glasses."
            }
            Column(Modifier.padding(20.dp, 14.dp)) {
                Text("Glasses", fontWeight = FontWeight.Bold)
                Text(text, color = Muted, fontSize = 14.sp)
                if (linked) TextButton(onClick = { Store.forgetGlasses() }, contentPadding = PaddingValues(0.dp)) { Text("Forget paired glasses") }
            }
        }
        item {
            Column(Modifier.padding(20.dp, 4.dp).clip(RoundedCornerShape(12.dp)).background(Color.White).padding(16.dp)) {
                Text("Open ClearSight on your G2", fontWeight = FontWeight.Bold)
                Text(
                    "1. In the Even app, turn on Developer Mode.\n" +
                        "2. Tap Scan QR and scan the ClearSight code from the project page on a computer. It opens http://127.0.0.1:${LinkServer.PORT}, which is this app.\n" +
                        "3. Allow the pairing prompt here.",
                    color = Ink, fontSize = 14.sp, lineHeight = 20.sp, modifier = Modifier.padding(top = 6.dp),
                )
            }
        }
        item { Section("Mode") }
        item {
            FlowRow(Modifier.padding(horizontal = 20.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(selected = state.manualMode == null, onClick = { Store.setManualMode(null) }, label = { Text("Auto") })
                Mode.entries.forEach { m ->
                    FilterChip(selected = state.manualMode == m, onClick = { Store.setManualMode(m) }, label = { Text(m.label) })
                }
            }
            Text(
                "Auto uses your calendar for meetings and 8 to 5 on weekdays for Desk. Pick Driving or Workbench by hand, here or from the glasses.",
                color = Muted, fontSize = 13.sp, modifier = Modifier.padding(20.dp, 6.dp),
            )
        }
        item { Section("Updates") }
        item {
            Column(Modifier.padding(horizontal = 20.dp)) {
                Text("ClearSight ${BuildConfig.VERSION_NAME}")
                if (status.isNotBlank()) Text(status, color = Muted, fontSize = 14.sp)
                OutlinedButton(onClick = { scope.launch { Updater.check(force = true) } }, modifier = Modifier.padding(top = 6.dp)) { Text("Check for updates") }
            }
        }
    }
}

@Composable
private fun Step(title: String, detail: String, done: Boolean, fix: () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(20.dp, 10.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(10.dp).clip(CircleShape).background(if (done) Lens else Color(0xFFC4572D)))
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(title, fontWeight = FontWeight.Bold)
            Text(detail, color = Muted, fontSize = 14.sp)
        }
        if (!done) Button(onClick = fix, colors = ButtonDefaults.buttonColors(containerColor = Accent)) { Text("Turn on") }
    }
}
