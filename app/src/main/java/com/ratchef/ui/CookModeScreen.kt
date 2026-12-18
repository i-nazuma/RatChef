package com.ratchef.ui

import android.Manifest
import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ratchef.cook.CookTimer
import com.ratchef.cook.CookTimers
import com.ratchef.core.CookSteps
import com.ratchef.core.Ingredient
import com.ratchef.core.Metric
import com.ratchef.core.Quantities
import com.ratchef.core.Recipe
import com.ratchef.core.ShoppingMerger
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.util.Locale

/**
 * Cooking step by step: one big step per page, its timers as buttons, the ingredients it needs,
 * screen kept on, optional read-aloud, and "wave over the phone" to turn pages without touching it.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun CookModeScreen(vm: AppViewModel, recipe: Recipe, factor: Double, onClose: () -> Unit) {
    val context = LocalContext.current
    val shown = vm.shown(recipe)
    val metric = vm.settings.metric
    val ingredients = remember(shown, factor, metric) {
        shown.ingredients.map { i -> ShoppingMerger.tidy(i.scaled(factor).let { if (metric) Metric.convert(it) else it }) }
    }
    val steps = remember(shown, metric) { shown.steps.map { if (metric) Metric.convertText(it) else it } }
    val perStep = remember(steps, ingredients) { CookSteps.ingredientsPerStep(steps, ingredients) }
    val checked = remember(recipe.id) { mutableStateListOf<Int>() }
    val pages = steps.size + 1 // last page: done
    val pager = rememberPagerState(initialPage = vm.cookStep(recipe.id).coerceIn(0, pages - 1)) { pages }
    val scope = rememberCoroutineScope()
    var allSheet by remember { mutableStateOf(false) }

    // Keep the screen on while cooking.
    val view = LocalView.current
    DisposableEffect(Unit) {
        view.keepScreenOn = true
        onDispose { view.keepScreenOn = false }
    }

    LaunchedEffect(pager.currentPage) { vm.saveCookStep(recipe.id, pager.currentPage) }

    fun next() = scope.launch { if (pager.currentPage < pages - 1) pager.animateScrollToPage(pager.currentPage + 1) }
    fun back() = scope.launch { if (pager.currentPage > 0) pager.animateScrollToPage(pager.currentPage - 1) }

    // Wave over the top of the phone: once = next, twice = back.
    val hasSensor = remember { proximitySensor(context) != null }
    var waveOn by remember { mutableStateOf(vm.settings.waveGesture) }
    var waveFlash by remember { mutableStateOf("") }
    if (hasSensor && waveOn) {
        WaveGesture(
            onSingle = { waveFlash = "→"; next() },
            onDouble = { waveFlash = "←"; back() },
        )
    }
    LaunchedEffect(waveFlash) { if (waveFlash.isNotEmpty()) { delay(700); waveFlash = "" } }

    // Read each step aloud.
    var readAloud by remember { mutableStateOf(vm.settings.readAloud) }
    val tts = rememberTts(if ((vm.recipeTarget ?: recipe.lang) == "de") Locale.GERMAN else Locale.ENGLISH)
    LaunchedEffect(pager.currentPage, readAloud) {
        val p = pager.currentPage
        if (readAloud && p < steps.size) tts.value?.speak("${p + 1}. ${steps[p]}", TextToSpeech.QUEUE_FLUSH, null, "step$p")
        else tts.value?.stop()
    }

    // Notifications are needed for timers to ring with the phone locked.
    val askNotify = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {}
    fun startTimer(step: Int, label: String, seconds: Int) {
        if (Build.VERSION.SDK_INT >= 33) askNotify.launch(Manifest.permission.POST_NOTIFICATIONS)
        CookTimers.start(context, "Step ${step + 1} · $label", shown.title, seconds)
    }

    BackHandler(onBack = onClose)

    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surface) {
        Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding()) {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(horizontal = 4.dp)) {
                IconButton(onClick = onClose) { Icon(Icons.Filled.Close, "Close") }
                Text(
                    shown.title,
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                IconButton(onClick = { allSheet = true }) { Icon(Icons.AutoMirrored.Filled.List, "All ingredients") }
                if (hasSensor) {
                    TextButton(onClick = {
                        waveOn = !waveOn
                        vm.updateSettings(vm.settings.copy(waveGesture = waveOn))
                    }) {
                        Text("👋", textDecoration = if (waveOn) null else TextDecoration.LineThrough, modifier = Modifier.alpha(if (waveOn) 1f else 0.4f))
                    }
                }
                TextButton(onClick = {
                    readAloud = !readAloud
                    vm.updateSettings(vm.settings.copy(readAloud = readAloud))
                }) { Text(if (readAloud) "🔊" else "🔇") }
            }
            LinearProgressIndicator(
                progress = { (pager.currentPage + 1f) / pages },
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
            )
            AnimatedVisibility(visible = hasSensor && waveOn && pager.currentPage == 0) {
                Text(
                    "👋 Wave over the top of the phone: next step · wave twice: back",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp),
                )
            }

            HorizontalPager(state = pager, modifier = Modifier.weight(1f)) { page ->
                if (page < steps.size) {
                    StepPage(
                        number = page + 1,
                        total = steps.size,
                        text = steps[page],
                        stepIngredients = perStep[page].map { it to ingredients[it] },
                        checked = checked,
                        onTimer = { label, secs -> startTimer(page, label, secs) },
                    )
                } else {
                    DonePage(
                        onCooked = { vm.finishCooking(recipe.id, logIt = true); onClose() },
                        onClose = { vm.finishCooking(recipe.id, logIt = false); onClose() },
                    )
                }
            }

            TimerDock()

            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
            ) {
                OutlinedButton(onClick = { back() }, enabled = pager.currentPage > 0) { Text("Back") }
                Text(
                    if (waveFlash.isNotEmpty()) waveFlash
                    else if (pager.currentPage < steps.size) "${pager.currentPage + 1} / ${steps.size}" else "Done",
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.weight(1f),
                    textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                )
                Button(onClick = { next() }, enabled = pager.currentPage < pages - 1) { Text("Next") }
            }
        }
    }

    if (allSheet) AlertDialog(
        onDismissRequest = { allSheet = false },
        title = { Text("Ingredients") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                ingredients.forEachIndexed { k, ing -> IngredientCheckRow(k, ing, checked) }
            }
        },
        confirmButton = { TextButton(onClick = { allSheet = false }) { Text("Close") } },
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun StepPage(
    number: Int,
    total: Int,
    text: String,
    stepIngredients: List<Pair<Int, Ingredient>>,
    checked: MutableList<Int>,
    onTimer: (String, Int) -> Unit,
) {
    val timers = remember(text) { CookSteps.timers(text) }
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 16.dp),
    ) {
        Text(
            "Step $number of $total",
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.primary,
        )
        Spacer(Modifier.height(8.dp))
        Text(text, fontSize = 26.sp, lineHeight = 36.sp, fontFamily = FontFamily.Serif)
        if (timers.isNotEmpty()) {
            Spacer(Modifier.height(16.dp))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                timers.forEach { t ->
                    FilledTonalButton(onClick = { onTimer(t.label, t.seconds) }) {
                        Icon(Icons.Filled.PlayArrow, null, Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("⏱ ${t.label}")
                    }
                }
            }
        }
        if (stepIngredients.isNotEmpty()) {
            Spacer(Modifier.height(20.dp))
            Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh)) {
                Column(Modifier.padding(vertical = 6.dp)) {
                    Text(
                        "For this step",
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(start = 16.dp, top = 6.dp),
                    )
                    stepIngredients.forEach { (k, ing) -> IngredientCheckRow(k, ing, checked) }
                }
            }
        }
    }
}

@Composable
private fun IngredientCheckRow(index: Int, ing: Ingredient, checked: MutableList<Int>) {
    val on = index in checked
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.fillMaxWidth().clickable { if (on) checked.remove(index) else checked.add(index) }.padding(end = 12.dp),
    ) {
        Checkbox(checked = on, onCheckedChange = { if (on) checked.remove(index) else checked.add(index) })
        VeggieIcon(Veggie.forIngredient(ing.name), size = 20.dp, modifier = Modifier.alpha(if (on) 0.4f else 1f))
        Spacer(Modifier.width(10.dp))
        val amount = Quantities.formatAmount(ing.qty, ing.qtyMax, ing.unit)
        Text(
            (if (amount.isEmpty()) "" else "$amount ") + ing.name + if (ing.note.isEmpty()) "" else ", ${ing.note}",
            style = MaterialTheme.typography.bodyLarge,
            textDecoration = if (on) TextDecoration.LineThrough else null,
            color = if (on) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface,
        )
    }
}

@Composable
private fun DonePage(onCooked: () -> Unit, onClose: () -> Unit) {
    Column(
        Modifier.fillMaxSize().padding(24.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        VeggieRow(size = 28.dp)
        Spacer(Modifier.height(20.dp))
        Text("Enjoy your meal!", style = MaterialTheme.typography.headlineMedium)
        Spacer(Modifier.height(24.dp))
        Button(onClick = onCooked) { Text("Mark as cooked") }
        TextButton(onClick = onClose) { Text("Close without logging") }
    }
}

/** All running timers (from any recipe): countdown, pause, +1 min, remove. Pulses when done. */
/** Time after a wave in which a second one means "back". Longer = calmer, but "next" waits that long. */
private const val DOUBLE_WAVE_MS = 1200L

@Composable
fun TimerDock() {
    val context = LocalContext.current
    LaunchedEffect(Unit) { CookTimers.load(context) }
    val timers = CookTimers.timers
    if (timers.isEmpty()) return
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(timers.size) {
        while (true) {
            now = System.currentTimeMillis()
            delay(250)
        }
    }
    HorizontalDivider()
    Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        timers.forEach { t -> TimerRow(t, now) }
    }
}

@Composable
private fun TimerRow(t: CookTimer, now: Long) {
    val context = LocalContext.current
    val done = t.done(now)
    val pulse = rememberInfiniteTransition(label = "pulse")
    val a by pulse.animateFloat(1f, 0.45f, infiniteRepeatable(tween(500), RepeatMode.Reverse), label = "a")
    val bg by animateColorAsState(
        if (done) MaterialTheme.colorScheme.errorContainer else MaterialTheme.colorScheme.secondaryContainer, label = "bg",
    )
    Surface(color = bg, shape = MaterialTheme.shapes.medium, modifier = Modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(start = 12.dp)) {
            Column(Modifier.weight(1f).padding(vertical = 6.dp)) {
                Text(t.label, style = MaterialTheme.typography.labelMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(
                    if (done) "Done!" else format(t.leftMs(now)),
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.alpha(if (done) a else if (t.paused) 0.5f else 1f),
                )
            }
            if (!done) TextButton(onClick = { CookTimers.togglePause(context, t.id) }) { Text(if (t.paused) "Resume" else "Pause") }
            TextButton(onClick = { CookTimers.addMinute(context, t.id) }) { Text("+1 min") }
            IconButton(onClick = { CookTimers.remove(context, t.id) }) { Icon(Icons.Filled.Close, "Remove timer") }
        }
    }
}

private fun format(ms: Long): String {
    val s = (ms + 999) / 1000
    val h = s / 3600
    val m = (s % 3600) / 60
    val sec = s % 60
    return if (h > 0) String.format(Locale.ROOT, "%d:%02d:%02d", h, m, sec) else String.format(Locale.ROOT, "%d:%02d", m, sec)
}

// ------------------------------------------------------------------ wave gesture

private fun proximitySensor(context: Context): Sensor? =
    (context.getSystemService(Context.SENSOR_SERVICE) as? SensorManager)?.getDefaultSensor(Sensor.TYPE_PROXIMITY)

/**
 * A hand passing over the proximity sensor (top edge of the phone) is a "wave": near, then far
 * again within 1.5 s. Two waves within 0.7 s count as a double wave. Covering the phone for longer
 * (lying face down, in a pocket) does nothing.
 */
@Composable
private fun WaveGesture(onSingle: () -> Unit, onDouble: () -> Unit) {
    val context = LocalContext.current
    val single by rememberUpdatedState(onSingle)
    val double by rememberUpdatedState(onDouble)
    DisposableEffect(Unit) {
        val sm = context.getSystemService(Context.SENSOR_SERVICE) as SensorManager
        val sensor = sm.getDefaultSensor(Sensor.TYPE_PROXIMITY)
        val handler = Handler(Looper.getMainLooper())
        var nearSince = 0L
        var near = false
        var pendingSingle: Runnable? = null
        val listener = object : SensorEventListener {
            override fun onSensorChanged(e: SensorEvent) {
                val range = sensor?.maximumRange ?: 5f
                val isNear = e.values[0] < minOf(range, 5f)
                val now = System.currentTimeMillis()
                if (isNear && !near) {
                    near = true
                    nearSince = now
                } else if (!isNear && near) {
                    near = false
                    if (now - nearSince > 1500) return // covered, not a wave
                    val p = pendingSingle
                    if (p != null) {
                        handler.removeCallbacks(p)
                        pendingSingle = null
                        double()
                    } else {
                        val r = Runnable { pendingSingle = null; single() }
                        pendingSingle = r
                        handler.postDelayed(r, DOUBLE_WAVE_MS)
                    }
                }
            }

            override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}
        }
        if (sensor != null) sm.registerListener(listener, sensor, SensorManager.SENSOR_DELAY_UI)
        onDispose {
            sm.unregisterListener(listener)
            pendingSingle?.let { handler.removeCallbacks(it) }
        }
    }
}

// ------------------------------------------------------------------ read aloud

@Composable
private fun rememberTts(locale: Locale): androidx.compose.runtime.State<TextToSpeech?> {
    val context = LocalContext.current
    val state = remember { mutableStateOf<TextToSpeech?>(null) }
    DisposableEffect(locale) {
        var engine: TextToSpeech? = null
        engine = TextToSpeech(context) { status ->
            if (status == TextToSpeech.SUCCESS) {
                engine?.language = locale
                state.value = engine
            }
        }
        onDispose {
            state.value = null
            engine?.stop()
            engine?.shutdown()
        }
    }
    return state
}
