package com.example.game2048.app.ui

import android.graphics.Typeface
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.material3.ButtonDefaults
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.game2048.app.engine.GameConfig
import com.example.game2048.app.engine.GameSession
import com.example.game2048.app.engine.GameSetup
import com.example.game2048.app.engine.SeedOption
import com.example.game2048.app.engine.SetupChoice
import com.example.game2048.app.engine.UndoDepth
import com.example.game2048.app.persistence.SaveStore
import android.widget.Toast
import com.example.game2048.app.ui.board.PlayScreenView
import game2048.GameRules
import game2048.GameScreenSession
import game2048.ScreenHost
import game2048.SeededRandom
import java.text.DateFormat
import java.util.Date

/**
 * Owns the live run and its saved copy, and hosts the shared game screen ([GameScreenSession]).
 *
 * The run is written to storage when the activity pauses, not on every move: nothing between a
 * swipe and its first frame touches the disk.
 */
class GameController(
    private val store: SaveStore,
    val session: GameSession,
    initialRunId: String?,
    private val number: Long?,
    starred: Boolean,
) : ScreenHost {
    var runId: String? = initialRunId
        private set
    private var isStarred = starred
    private var dirty = false
    private var view: PlayScreenView? = null

    val gameType: Int get() = session.config.gameType

    /** The game screen for this run. */
    val screen: GameScreenSession = GameScreenSession(session.engineController, this)

    init {
        persist()
    }

    fun attach(view: PlayScreenView?) {
        this.view = view
        view?.invalidate()
    }

    override val starred: Boolean get() = isStarred

    /** Star toggle: a lost run cannot be starred. */
    override fun toggleStar() {
        val id = runId ?: return
        if (session.snapshot.isGameOver) {
            view?.let { Toast.makeText(it.context, "A lost game cannot be saved.", Toast.LENGTH_SHORT).show() }
            return
        }
        isStarred = !isStarred
        store.setStarred(id, isStarred)
    }

    override fun onGameChanged() {
        dirty = true
    }

    /**
     * Activity start: the records are cleared and the run is restored from
     * its save (random stream rewound, Threes score recalculated), then shown.
     */
    fun onStart() {
        screen.onStart()
        view?.invalidate()
    }

    /** Activity pause or leaving the game: write the run. */
    fun flush() {
        if (!dirty) return
        persist()
        dirty = false
    }

    private fun persist() {
        runId = store.save(runId, session, number) ?: runId
        runId?.let { store.setActive(it) }
    }
}

@Composable
fun Game2048App(store: SaveStore) {
    var controller by remember { mutableStateOf<GameController?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var setup by remember { mutableStateOf(SetupChoice()) }
    val current = controller

    Game2048Theme {
        Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
            if (current == null) {
                SetupScreen(
                    store = store,
                    choice = setup,
                    onChoiceChange = { setup = it },
                    error = error,
                    onStart = { choice ->
                        runCatching {
                            val config = GameSetup.toConfig(choice)
                            val best = store.bestScore(config.gameType, config.columns, config.rows)
                            val session = GameSession.start(config, best) { store.recordBest(config, it) }
                            GameController(store, session, null, null, starred = false)
                        }.onSuccess {
                            error = null
                            controller = it
                        }.onFailure { error = it.message ?: "Could not start the game" }
                    },
                    onResume = { info ->
                        val session = store.load(info.id)
                        if (session == null) {
                            error = "That saved game could not be read"
                        } else {
                            error = null
                            controller = GameController(store, session, info.id, info.number, info.starred)
                        }
                    },
                )
            } else {
                GameScreen(
                    controller = current,
                    onExit = {
                        current.flush()
                        controller = null
                    },
                )
            }
        }
    }
}

@Composable
fun Game2048Theme(content: @Composable () -> Unit) {
    // Light only, in the game's own palette, like the game screen and the web build.
    val scheme = lightColorScheme(
        primary = Selected, onPrimary = SelectedText, background = Cream, surface = Cream,
        onBackground = Ink, onSurface = Ink, surfaceVariant = CardBg, onSurfaceVariant = Muted,
    )
    MaterialTheme(colorScheme = scheme, content = content)
}

// The game's palette.
val Accent = Color(0xFFF67C5F)
val Cream = Color(0xFFFAF8EF)
val Ink = Color(0xFF776E65)
val Muted = Color(0xFF9C9086)
val CardBg = Color(0xFFF2ECE2)
val Track = Color(0xFFE6DDD1)
val Selected = Color(0xFF8F7A66)
val SelectedText = Color(0xFFF9F6F2)
val Frame = Color(0xFFBBADA0)
val FrameText = Color(0xFFEEE4DA)

@Composable
private fun AppVersionLabel() {
    val context = LocalContext.current
    val version = remember {
        try {
            context.packageManager.getPackageInfo(context.packageName, 0).versionName
        } catch (e: Exception) {
            null
        }
    }
    if (version != null) {
        Text(
            "Version $version",
            fontSize = 12.sp,
            color = Ink.copy(alpha = 0.6f),
            modifier = Modifier.fillMaxWidth(),
            textAlign = androidx.compose.ui.text.style.TextAlign.Center,
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
private fun SetupScreen(
    store: SaveStore,
    choice: SetupChoice,
    onChoiceChange: (SetupChoice) -> Unit,
    error: String?,
    onStart: (SetupChoice) -> Unit,
    onResume: (SaveStore.RunInfo) -> Unit,
) {
    var revision by remember { mutableIntStateOf(0) }
    val runs = remember(revision) { store.listRuns().filter { !it.lost } }
    var loadOpen by remember { mutableStateOf(false) }
    var moreModesOpen by remember { mutableStateOf(false) }
    var pendingDelete by remember { mutableStateOf<SaveStore.RunInfo?>(null) }

    val matching = runs.firstOrNull { run ->
        val c = run.config
        c.gameType == choice.gameType && c.columns == choice.width && c.rows == choice.height
    }

    Scaffold(
        containerColor = Cream,
        bottomBar = {
            Column(
                Modifier
                    .fillMaxWidth()
                    .background(Cream)
                    .navigationBarsPadding()
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (error != null) Text(error, color = MaterialTheme.colorScheme.error, fontSize = 14.sp)
                AppVersionLabel()
                Button(
                    onClick = { onStart(choice) },
                    modifier = Modifier.fillMaxWidth().height(52.dp),
                    shape = RoundedCornerShape(10.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = Accent, contentColor = Color.White),
                ) { Text("New game", fontSize = 17.sp, fontWeight = FontWeight.Bold) }
                if (matching != null || runs.isNotEmpty()) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (matching != null) {
                            SecondaryButton("Continue", Modifier.weight(1f)) { onResume(matching) }
                        }
                        if (runs.isNotEmpty()) {
                            SecondaryButton("Saved games (${runs.size})", Modifier.weight(1f)) { loadOpen = true }
                        }
                    }
                }
            }
        },
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("2048", fontFamily = clearSans(), fontSize = 52.sp, color = Ink, modifier = Modifier.weight(1f))
                Column(
                    Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .background(Frame)
                        .padding(horizontal = 16.dp, vertical = 6.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Text("BEST", fontFamily = clearSans(), fontSize = 12.sp, color = FrameText)
                    Text(
                        "${store.bestScore(choice.gameType, choice.width, choice.height)}",
                        fontFamily = clearSans(), fontSize = 20.sp, color = Color.White,
                    )
                }
            }

            Section("Mode") {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    GameSetup.MODES.filter { it.first in GameSetup.MAIN_MODES }.forEach { (type, name) ->
                        Pill(name, choice.gameType == type) { onChoiceChange(choice.copy(gameType = type)) }
                    }
                    // Less played modes live under More; it shows the chosen one when it is one of them.
                    val moreChoice = GameSetup.MORE_MODES.firstOrNull { it.first == choice.gameType }
                    Pill(moreChoice?.let { "More: ${it.second}" } ?: "More…", moreChoice != null) { moreModesOpen = true }
                }
                GameSetup.MODE_NOTES[choice.gameType]?.let { note ->
                    Text(note, fontSize = 13.sp, color = Ink.copy(alpha = 0.75f), modifier = Modifier.padding(top = 8.dp))
                }
            }

            Section("Board", trailing = "${choice.width} × ${choice.height}") {
                LabeledRow("Width") {
                    Segmented((GameSetup.MIN_SIDE..GameSetup.MAX_SIDE).map { "$it" }, choice.width - GameSetup.MIN_SIDE) {
                        onChoiceChange(choice.copy(width = it + GameSetup.MIN_SIDE))
                    }
                }
                LabeledRow("Height") {
                    Segmented((GameSetup.MIN_SIDE..GameSetup.MAX_SIDE).map { "$it" }, choice.height - GameSetup.MIN_SIDE) {
                        onChoiceChange(choice.copy(height = it + GameSetup.MIN_SIDE))
                    }
                }
            }

            Section("Undo") {
                val depths = UndoDepth.entries
                Segmented(depths.map { it.label }, depths.indexOf(choice.undoDepth)) {
                    onChoiceChange(choice.copy(undoDepth = depths[it]))
                }
            }

            if (choice.showsSpawnMode) {
                Section("New tiles") {
                    val modes = listOf(SeededRandom.MODE_FOUR_EVERY_FIFTH, SeededRandom.MODE_RANDOM)
                    Segmented(listOf("Every 5th is a 4", "Random 2 or 4"), modes.indexOf(choice.spawnMode)) {
                        onChoiceChange(choice.copy(spawnMode = modes[it]))
                    }
                }
            }

            Section("Seed") {
                val options = SeedOption.entries
                Segmented(options.map { it.label }, options.indexOf(choice.seedOption)) {
                    onChoiceChange(choice.copy(seedOption = options[it]))
                }
                if (choice.seedOption == SeedOption.SET) {
                    OutlinedTextField(
                        value = choice.seedText,
                        onValueChange = { onChoiceChange(choice.copy(seedText = it)) },
                        placeholder = { Text("Whole number, e.g. 12345") },
                        singleLine = true,
                        shape = RoundedCornerShape(10.dp),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                Text(choice.seedOption.note, fontSize = 13.sp, color = Muted, lineHeight = 18.sp)
            }
        }
    }

    if (moreModesOpen) {
        AlertDialog(
            onDismissRequest = { moreModesOpen = false },
            title = { Text("More modes") },
            text = {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    GameSetup.MORE_MODES.forEach { (type, name, tagline) ->
                        val selected = choice.gameType == type
                        Card(
                            modifier = Modifier.fillMaxWidth(),
                            colors = CardDefaults.cardColors(containerColor = if (selected) Selected else CardBg),
                            onClick = {
                                onChoiceChange(choice.copy(gameType = type))
                                moreModesOpen = false
                            },
                        ) {
                            Column(Modifier.padding(horizontal = 14.dp, vertical = 10.dp)) {
                                Text(name, fontWeight = FontWeight.Bold, color = if (selected) SelectedText else Ink)
                                Text(
                                    tagline,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = if (selected) SelectedText else Muted,
                                )
                            }
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { moreModesOpen = false }) { Text("Close") } },
        )
    }

    if (loadOpen) {
        AlertDialog(
            onDismissRequest = { loadOpen = false },
            title = { Text("Saved games") },
            text = {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    runs.forEach { run ->
                        Card(
                            modifier = Modifier.fillMaxWidth(),
                            colors = CardDefaults.cardColors(containerColor = CardBg),
                            onClick = { loadOpen = false; onResume(run) },
                        ) {
                            Column(Modifier.padding(12.dp)) {
                                Text(
                                    "${if (run.starred) "★ Saved" else "Recent"} · Game ${run.number} · ${modeName(run.config.gameType)}",
                                    fontWeight = FontWeight.Bold,
                                )
                                Text(
                                    "${run.config.columns}x${run.config.rows} · score ${run.score} · ${run.moves} moves · ${seedLabel(run.config)} · " +
                                        DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT)
                                            .format(Date(run.updatedAt)),
                                    style = MaterialTheme.typography.bodySmall,
                                )
                                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                    TextButton(onClick = {
                                        store.setStarred(run.id, !run.starred)
                                        revision++
                                    }) { Text(if (run.starred) "Unstar" else "Star") }
                                    TextButton(onClick = { pendingDelete = run }) { Text("Delete") }
                                }
                            }
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { loadOpen = false }) { Text("Close") } },
        )
    }

    pendingDelete?.let { run ->
        AlertDialog(
            onDismissRequest = { pendingDelete = null },
            title = { Text("Delete game ${run.number}?") },
            text = { Text("This removes the saved run and its undo history.") },
            confirmButton = {
                TextButton(onClick = {
                    store.delete(run.id)
                    pendingDelete = null
                    revision++
                }) { Text("Delete") }
            },
            dismissButton = { TextButton(onClick = { pendingDelete = null }) { Text("Cancel") } },
        )
    }
}

@Composable
private fun clearSans(): FontFamily {
    val context = LocalContext.current
    return remember {
        runCatching { FontFamily(Typeface.createFromAsset(context.assets, "fonts/ClearSans-Bold.ttf")) }
            .getOrDefault(FontFamily.Default)
    }
}

/** A titled group on a soft card. */
@Composable
private fun Section(title: String, trailing: String? = null, content: @Composable () -> Unit) {
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(CardBg)
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(title.uppercase(), fontSize = 12.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.sp, color = Muted,
                modifier = Modifier.weight(1f))
            if (trailing != null) Text(trailing, fontSize = 13.sp, fontWeight = FontWeight.Bold, color = Ink)
        }
        content()
    }
}

@Composable
private fun LabeledRow(label: String, content: @Composable () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(label, fontSize = 14.sp, color = Ink, modifier = Modifier.width(60.dp))
        Box(Modifier.weight(1f)) { content() }
    }
}

/** Equal-width options in one rounded track; the chosen one is filled. */
@Composable
private fun Segmented(labels: List<String>, selected: Int, onSelect: (Int) -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .height(40.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(Track)
            .padding(3.dp),
    ) {
        labels.forEachIndexed { index, label ->
            val on = index == selected
            Box(
                Modifier
                    .weight(1f)
                    .fillMaxHeight()
                    .clip(RoundedCornerShape(8.dp))
                    .background(if (on) Selected else Color.Transparent)
                    .clickable { onSelect(index) },
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    label,
                    fontSize = 13.sp,
                    fontWeight = if (on) FontWeight.Bold else FontWeight.Medium,
                    color = if (on) SelectedText else Ink,
                    maxLines = 1,
                )
            }
        }
    }
}

@Composable
private fun Pill(label: String, selected: Boolean, onClick: () -> Unit) {
    Box(
        Modifier
            .height(40.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(if (selected) Selected else Track)
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(label, fontSize = 14.sp, fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
            color = if (selected) SelectedText else Ink)
    }
}

@Composable
private fun SecondaryButton(label: String, modifier: Modifier, onClick: () -> Unit) {
    Box(
        modifier
            .height(46.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(Track)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Text(label, fontSize = 15.sp, fontWeight = FontWeight.Bold, color = Ink, maxLines = 1)
    }
}

fun modeName(gameType: Int): String =
    GameSetup.MODES.firstOrNull { it.first == gameType }?.second ?: GameRules.gameName(gameType)

/** The run's seed option for the saved-games list. */
private fun seedLabel(config: GameConfig): String = when {
    config.rngMode == SeededRandom.RNG_FRESH -> "Random"
    config.seeded -> "Seed ${config.seed}"
    else -> "Random seed ${config.seed}"
}
