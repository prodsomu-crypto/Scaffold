package org.studiotouch.app

import android.Manifest
import android.content.pm.PackageManager
import android.os.Bundle
import android.provider.OpenableColumns
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import com.rmsl.juce.Java
import java.io.File

private val Bg = Color(0xff101216)
private val Panel = Color(0xff191d23)
private val Panel2 = Color(0xff222832)
private val Line = Color(0xff303844)
private val Muted = Color(0xff909ba9)
private val Ink = Color(0xffedf1f5)
private val Accent = Color(0xff8bdecf)
private val TrackColours = listOf(
    Color(0xff71c8ba), Color(0xffa88be8), Color(0xffe4a45c),
    Color(0xff76a7e8), Color(0xffe58b9e), Color(0xffb4cc77)
)

private enum class EditorTab(val shortLabel: String, val fullLabel: String) {
    ARRANGE("SEQ", "SEQUENCER"), PIANO("ROLL", "PIANO ROLL"), AUTOMATION("AUTO", "AUTOMATION"), MIXER("MIX", "MIXER")
}

private class TrackUi(
    val name: String,
    val colour: Color,
    val patterns: MutableList<Int> = mutableStateListOf(0),
    val midi: Boolean = true
) {
    var volume by mutableFloatStateOf(0f)
}

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.statusBarColor = android.graphics.Color.rgb(16, 18, 22)
        window.navigationBarColor = android.graphics.Color.rgb(16, 18, 22)
        setContent { AuroraApp() }
    }
}

@Composable
private fun AuroraApp() {
    val context = LocalContext.current
    val tracks = remember { mutableStateListOf<TrackUi>() }
    var ready by remember { mutableStateOf(false) }
    var engineError by remember { mutableStateOf("") }
    var playing by remember { mutableStateOf(false) }
    var recording by remember { mutableStateOf(false) }
    var bpm by remember { mutableIntStateOf(100) }
    var tab by remember { mutableStateOf(EditorTab.ARRANGE) }
    var selectedTrack by remember { mutableIntStateOf(0) }
    var selectedPattern by remember { mutableIntStateOf(0) }
    var browserOpen by remember { mutableStateOf(false) }
    var pianoOpen by remember { mutableStateOf(false) }
    var notes by remember { mutableStateOf(setOf<Pair<Int, Int>>()) }

    LaunchedEffect(Unit) {
        try {
            Java.initialiseJUCE(context.applicationContext)
            ready = NativeBridge.initialise(context.filesDir.absolutePath)
            if (ready) {
                bpm = NativeBridge.getTempo().coerceIn(40, 240)
                val count = NativeBridge.trackCount()
                for (index in 0 until count) {
                    val isMidi = NativeBridge.trackIsMidi(index)
                    val hasAudio = NativeBridge.trackHasAudioClip(index)
                    val patterns = mutableStateListOf<Int>()
                    patterns.addAll(
                        NativeBridge.trackClipBars(index).split(";")
                            .mapNotNull { it.toIntOrNull() }
                            .distinct()
                            .sorted()
                    )
                    val trackUi = TrackUi(
                        name = NativeBridge.trackName(index).ifBlank { "Track ${index + 1}" },
                        colour = TrackColours[index % TrackColours.size],
                        patterns = patterns,
                        midi = isMidi
                    )
                    trackUi.volume = NativeBridge.trackVolumeDb(index).coerceIn(-36f, 6f)
                    tracks.add(trackUi)
                }
            } else {
                engineError = "Audio engine could not start."
            }
        } catch (error: Throwable) {
            engineError = error.message ?: "Audio engine could not start."
        }
    }

    fun refreshTrackBars(trackIndex: Int) {
        val track = tracks.getOrNull(trackIndex) ?: return
        val bars = NativeBridge.trackClipBars(trackIndex).split(";")
            .mapNotNull { it.toIntOrNull() }
            .distinct()
            .sorted()
        track.patterns.clear()
        track.patterns.addAll(bars)
    }

    val audioPicker = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null && ready) {
            try {
                val displayName = context.contentResolver.query(
                    uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null
                )?.use { cursor ->
                    if (cursor.moveToFirst()) cursor.getString(0) else null
                } ?: "audio.wav"

                val safeName = displayName.replace(Regex("[^A-Za-z0-9._-]"), "_")
                    .ifBlank { "audio.wav" }
                val importFolder = File(context.filesDir, "ImportedAudio").apply { mkdirs() }
                val destination = File(importFolder, "${System.currentTimeMillis()}_$safeName")
                val input = context.contentResolver.openInputStream(uri)
                    ?: throw IllegalStateException("Could not open the selected audio file.")
                input.use { source ->
                    destination.outputStream().use { target -> source.copyTo(target) }
                }

                var targetTrack = if (tracks.getOrNull(selectedTrack)?.midi == false) selectedTrack else -1
                if (targetTrack < 0) {
                    val name = "Audio ${tracks.count { !it.midi } + 1}"
                    targetTrack = NativeBridge.addAudioTrack(name)
                    if (targetTrack >= 0) {
                        tracks.add(TrackUi(name, TrackColours[targetTrack % TrackColours.size], mutableStateListOf<Int>(), false))
                    }
                }

                if (targetTrack >= 0 && NativeBridge.importAudioFile(destination.absolutePath, targetTrack)) {
                    refreshTrackBars(targetTrack)
                    selectedTrack = targetTrack
                    tab = EditorTab.ARRANGE
                    engineError = ""
                } else {
                    engineError = "Tracktion could not import that audio file."
                }
            } catch (error: Throwable) {
                engineError = error.message ?: "Audio import failed."
            }
        }
    }

    val recordPermission = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted && ready && tracks.getOrNull(selectedTrack)?.midi == false) {
            recording = NativeBridge.record(selectedTrack)
            if (!recording) engineError = "No enabled audio input was found."
        }
    }

    fun importAudio() {
        audioPicker.launch(arrayOf("audio/*"))
    }

    fun choosePattern(trackIndex: Int, patternIndex: Int) {
        selectedTrack = trackIndex
        selectedPattern = patternIndex
        NativeBridge.selectPattern(trackIndex, patternIndex)
        notes = NativeBridge.listNotes(trackIndex, patternIndex)
            .split(";")
            .mapNotNull { item ->
                val parts = item.split(",")
                if (parts.size == 2) {
                    val pitch = parts[0].toIntOrNull()
                    val beat = parts[1].toIntOrNull()
                    if (pitch != null && beat != null) pitch to beat else null
                } else null
            }.toSet()
        tab = EditorTab.PIANO
    }

    Column(
        modifier = Modifier.fillMaxSize().background(Bg)
    ) {
        TopBar(
            ready = ready,
            pianoOpen = pianoOpen,
            onSave = { if (ready) NativeBridge.save() },
            onBrowser = { browserOpen = !browserOpen },
            onPiano = { pianoOpen = !pianoOpen }
        )

        TransportBar(
            bpm = bpm,
            playing = playing,
            recording = recording,
            ready = ready,
            onBpm = {
                bpm = it
                if (ready) NativeBridge.setTempo(it)
            },
            onPlay = {
                if (ready) {
                    NativeBridge.play()
                    playing = !playing
                }
            },
            onStop = {
                if (ready) {
                    if (recording && tracks.getOrNull(selectedTrack)?.midi == false) {
                        recording = NativeBridge.record(selectedTrack)
                        if (!recording) refreshTrackBars(selectedTrack)
                    }
                    NativeBridge.stop()
                }
                playing = false
                recording = false
            },
            onRecord = {
                if (!ready) return@TransportBar
                if (tracks.getOrNull(selectedTrack)?.midi != false) {
                    engineError = "Select an audio track before recording."
                    return@TransportBar
                }
                val granted = ContextCompat.checkSelfPermission(
                    context, Manifest.permission.RECORD_AUDIO
                ) == PackageManager.PERMISSION_GRANTED
                if (granted) {
                    val wasRecording = recording
                    recording = NativeBridge.record(selectedTrack)
                    if (wasRecording && !recording) refreshTrackBars(selectedTrack)
                    if (!wasRecording && !recording)
                        engineError = "No enabled audio input was found."
                } else {
                    recordPermission.launch(Manifest.permission.RECORD_AUDIO)
                }
            }
        )

        Row(
            Modifier.weight(1f).fillMaxWidth()
        ) {
            EditorRail(
                tab = tab,
                browserOpen = browserOpen,
                onTab = { tab = it },
                onProject = { browserOpen = !browserOpen }
            )

            Box(Modifier.weight(1f).fillMaxHeight()) {
                Column(Modifier.fillMaxSize()) {
                    if (engineError.isNotBlank()) {
                        Text(
                            engineError,
                            color = Color(0xffff9b9b),
                            fontSize = 11.sp,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                        )
                    }

                    Box(Modifier.weight(1f).fillMaxWidth()) {
                        when (tab) {
                            EditorTab.ARRANGE -> ArrangementEditor(
                                tracks = tracks,
                                selectedTrack = selectedTrack,
                                onSelectTrack = { selectedTrack = it },
                                onOpenPattern = ::choosePattern,
                                onAddPattern = { trackIndex, bar ->
                                    if (ready) {
                                        val created = NativeBridge.addPattern(trackIndex, bar)
                                        if (created >= 0) {
                                            tracks[trackIndex].patterns.add(bar)
                                            choosePattern(trackIndex, created)
                                        }
                                    }
                                },
                                onAddTrack = {
                                    if (ready) {
                                        val name = "MIDI ${tracks.count { it.midi } + 1}"
                                        val index = NativeBridge.addTrack(name)
                                        if (index >= 0) {
                                            tracks.add(TrackUi(name, TrackColours[index % TrackColours.size]))
                                            selectedTrack = index
                                        }
                                    }
                                },
                                onAddAudioTrack = {
                                    if (ready) {
                                        val name = "Audio ${tracks.count { !it.midi } + 1}"
                                        val index = NativeBridge.addAudioTrack(name)
                                        if (index >= 0) {
                                            tracks.add(TrackUi(name, TrackColours[index % TrackColours.size], mutableStateListOf<Int>(), false))
                                            selectedTrack = index
                                        }
                                    }
                                }
                            )
                            EditorTab.PIANO -> PianoRollEditor(
                                trackName = tracks.getOrNull(selectedTrack)?.name ?: "MIDI",
                                notes = notes,
                                onToggle = { pitch, beat ->
                                    if (ready) {
                                        NativeBridge.toggleNote(selectedTrack, pitch, beat.toDouble())
                                        notes = if ((pitch to beat) in notes) notes - (pitch to beat)
                                        else notes + (pitch to beat)
                                    }
                                },
                                onBack = { tab = EditorTab.ARRANGE }
                            )
                            EditorTab.MIXER -> MixerEditor(
                                tracks = tracks,
                                onVolume = { index, value ->
                                    tracks[index].volume = value
                                    if (ready) NativeBridge.setTrackVolume(index, value)
                                }
                            )
                            EditorTab.AUTOMATION -> AutomationEditor(
                                tracks = tracks,
                                selectedTrack = selectedTrack,
                                onSelectTrack = { selectedTrack = it }
                            )
                        }
                    }
                }

                if (browserOpen) {
                    BrowserPanel(
                        modifier = Modifier.align(Alignment.CenterEnd).width(248.dp).fillMaxHeight(),
                        onClose = { browserOpen = false },
                        onImportAudio = ::importAudio,
                        onAddEffect = { name ->
                            if (ready && !NativeBridge.addEffect(selectedTrack, name))
                                engineError = "Could not add $name to this track."
                        }
                    )
                }
            }
        }

        if (pianoOpen) {
            PianoKeyboard(
                trackName = tracks.getOrNull(selectedTrack)?.name ?: "No track selected",
                onNoteDown = { pitch ->
                    if (ready && tracks.getOrNull(selectedTrack)?.midi == true)
                        NativeBridge.previewNote(selectedTrack, pitch, 105)
                },
                onNoteUp = { pitch ->
                    if (ready && tracks.getOrNull(selectedTrack)?.midi == true)
                        NativeBridge.releasePreviewNote(selectedTrack, pitch)
                }
            )
        }

        BottomStatusBar(ready = ready, trackCount = tracks.size, bpm = bpm)
    }
}

@Composable
private fun TopBar(ready: Boolean, pianoOpen: Boolean, onSave: () -> Unit, onBrowser: () -> Unit, onPiano: () -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth().background(Panel).padding(horizontal = 13.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(Modifier.weight(1f)) {
            Text("AURORA", color = Accent, fontSize = 16.sp, fontWeight = FontWeight.Bold, letterSpacing = 2.sp)
            Text("Untitled project", color = Muted, fontSize = 11.sp)
        }
        SmallAction("PROJECT", onBrowser)
        Spacer(Modifier.width(6.dp))
        SmallAction(if (pianoOpen) "HIDE KEYS" else "PIANO", onPiano)
        Spacer(Modifier.width(6.dp))
        SmallAction("SAVE", onSave, enabled = ready)
        Spacer(Modifier.width(7.dp))
        Text("⋮", color = Ink, fontSize = 23.sp, modifier = Modifier.padding(horizontal = 5.dp))
    }
}

@Composable
private fun TransportBar(
    bpm: Int,
    playing: Boolean,
    recording: Boolean,
    ready: Boolean,
    onBpm: (Int) -> Unit,
    onPlay: () -> Unit,
    onStop: () -> Unit,
    onRecord: () -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth().background(Bg).padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(7.dp)
    ) {
        SmallAction(if (playing) "Ⅱ" else "▶", onPlay, enabled = ready, active = playing)
        SmallAction("■", onStop, enabled = ready)
        SmallAction("● REC", onRecord, enabled = ready, active = recording)
        Spacer(Modifier.weight(1f))
        Text("BPM", color = Muted, fontSize = 10.sp, fontWeight = FontWeight.Bold)
        SmallAction("−", { onBpm((bpm - 1).coerceAtLeast(40)) })
        Text("$bpm", color = Ink, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
        SmallAction("+", { onBpm((bpm + 1).coerceAtMost(240)) })
        Text("4/4", color = Muted, fontSize = 11.sp, modifier = Modifier.padding(start = 5.dp))
    }
}

@Composable
private fun EditorRail(
    tab: EditorTab,
    browserOpen: Boolean,
    onTab: (EditorTab) -> Unit,
    onProject: () -> Unit
) {
    Column(
        Modifier.width(54.dp).fillMaxHeight().background(Panel).padding(horizontal = 4.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        listOf(EditorTab.ARRANGE, EditorTab.PIANO, EditorTab.AUTOMATION, EditorTab.MIXER).forEach { item ->
            Box(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(6.dp))
                    .background(if (tab == item) Panel2 else Color.Transparent)
                    .clickable { onTab(item) }.padding(vertical = 11.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(item.shortLabel, color = if (tab == item) Accent else Muted, fontSize = 9.sp, fontWeight = FontWeight.Bold)
            }
        }
        Spacer(Modifier.weight(1f))
        Box(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(6.dp))
                .background(if (browserOpen) Panel2 else Color.Transparent)
                .clickable(onClick = onProject).padding(vertical = 11.dp),
            contentAlignment = Alignment.Center
        ) {
            Text("PRJ", color = if (browserOpen) Accent else Muted, fontSize = 9.sp, fontWeight = FontWeight.Bold)
        }
    }
}

@Composable
private fun PianoKeyboard(
    trackName: String,
    onNoteDown: (Int) -> Unit,
    onNoteUp: (Int) -> Unit
) {
    Column(Modifier.fillMaxWidth().background(Panel).padding(horizontal = 8.dp, vertical = 6.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
            Text("POP-UP PIANO", color = Ink, fontSize = 10.sp, fontWeight = FontWeight.Bold)
            Spacer(Modifier.width(8.dp))
            Text(trackName, color = Muted, fontSize = 9.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Spacer(Modifier.weight(1f))
            Text("HOLD TO PREVIEW", color = Muted, fontSize = 8.sp)
        }
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(top = 5.dp),
            horizontalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            (48..72).forEach { pitch ->
                val isSharp = pitch % 12 in setOf(1, 3, 6, 8, 10)
                Box(
                    Modifier.width(if (isSharp) 25.dp else 34.dp).height(72.dp)
                        .clip(RoundedCornerShape(bottomStart = 4.dp, bottomEnd = 4.dp))
                        .background(if (isSharp) Color(0xff252b33) else Color(0xffe5e8e7))
                        .border(1.dp, if (isSharp) Color(0xff39424d) else Color(0xffaeb7b7), RoundedCornerShape(bottomStart = 4.dp, bottomEnd = 4.dp))
                        .pointerInput(pitch) {
                            detectTapGestures(onPress = {
                                onNoteDown(pitch)
                                try {
                                    tryAwaitRelease()
                                } finally {
                                    onNoteUp(pitch)
                                }
                            })
                        },
                    contentAlignment = Alignment.BottomCenter
                ) {
                    Text(
                        noteName(pitch),
                        color = if (isSharp) Color(0xffc7d0d6) else Color(0xff333c42),
                        fontSize = 8.sp,
                        modifier = Modifier.padding(bottom = 5.dp)
                    )
                }
            }
        }
    }
}

@Composable
private fun ArrangementEditor(
    tracks: List<TrackUi>,
    selectedTrack: Int,
    onSelectTrack: (Int) -> Unit,
    onOpenPattern: (Int, Int) -> Unit,
    onAddPattern: (Int, Int) -> Unit,
    onAddTrack: () -> Unit,
    onAddAudioTrack: () -> Unit
) {
    Column(Modifier.fillMaxWidth().padding(top = 9.dp)) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 13.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text("ARRANGEMENT", color = Ink, fontSize = 12.sp, fontWeight = FontWeight.Bold)
            Spacer(Modifier.weight(1f))
            SmallAction("+ MIDI", onAddTrack)
            Spacer(Modifier.width(6.dp))
            SmallAction("+ AUDIO", onAddAudioTrack)
        }
        Row(Modifier.fillMaxWidth().padding(top = 5.dp)) {
            Box(Modifier.width(106.dp).height(30.dp).background(Panel))
            Row(Modifier.horizontalScroll(rememberScrollState()).background(Panel)) {
                (1..8).forEach { bar ->
                    Box(Modifier.width(56.dp).height(30.dp), contentAlignment = Alignment.Center) {
                        Text(bar.toString(), color = Muted, fontSize = 10.sp)
                    }
                }
            }
        }
        LazyColumn(Modifier.fillMaxWidth().weight(1f)) {
            items(tracks.size) { index ->
                val track = tracks[index]
                Row(
                    Modifier.fillMaxWidth().height(66.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(
                        Modifier.width(106.dp).fillMaxSize()
                            .background(if (selectedTrack == index) Panel2 else Panel)
                            .clickable { onSelectTrack(index) }
                            .padding(horizontal = 9.dp, vertical = 8.dp),
                        verticalArrangement = Arrangement.Center
                    ) {
                        Text(
                            track.name,
                            color = if (selectedTrack == index) Ink else track.colour,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(if (track.midi) "4 OSC" else "AUDIO IN", color = Muted, fontSize = 9.sp)
                    }
                    Row(
                        Modifier.weight(1f).fillMaxSize()
                            .horizontalScroll(rememberScrollState())
                            .background(Bg),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        (0..7).forEach { bar ->
                            val patternIndex = track.patterns.indexOf(bar)
                            Box(
                                Modifier.width(56.dp).fillMaxSize()
                                    .border(0.5.dp, Line)
                                    .clickable {
                                        if (patternIndex >= 0) {
                                            if (track.midi) onOpenPattern(index, patternIndex)
                                            else onSelectTrack(index)
                                        } else if (track.midi) {
                                            onAddPattern(index, bar)
                                        }
                                    },
                                contentAlignment = Alignment.Center
                            ) {
                                if (patternIndex >= 0) {
                                    Box(
                                        Modifier.padding(3.dp).fillMaxWidth().height(43.dp)
                                            .clip(RoundedCornerShape(5.dp))
                                            .background(track.colour.copy(alpha = 0.28f))
                                            .border(1.dp, track.colour.copy(alpha = 0.78f), RoundedCornerShape(5.dp))
                                            .clickable { onOpenPattern(index, patternIndex) },
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Text(if (track.midi) "MIDI" else "AUDIO", color = track.colour, fontSize = 9.sp, fontWeight = FontWeight.Bold)
                                    }
                                } else {
                                    Text("+", color = Line, fontSize = 17.sp)
                                }
                            }
                        }
                    }
                }
                Box(Modifier.fillMaxWidth().height(1.dp).background(Line))
            }
        }
        Text(
            "Tap an empty bar to create a MIDI pattern · Tap a clip to edit notes",
            color = Muted,
            fontSize = 10.sp,
            modifier = Modifier.padding(horizontal = 13.dp, vertical = 8.dp)
        )
    }
}

@Composable
private fun PianoRollEditor(
    trackName: String,
    notes: Set<Pair<Int, Int>>,
    onToggle: (Int, Int) -> Unit,
    onBack: () -> Unit
) {
    val pitches = (84 downTo 60).toList()
    Column(Modifier.fillMaxWidth().padding(top = 8.dp)) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 7.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            SmallAction("‹ ARRANGE", onBack)
            Column(Modifier.weight(1f).padding(start = 10.dp)) {
                Text("PIANO ROLL", color = Ink, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                Text(trackName, color = Muted, fontSize = 10.sp)
            }
            Text("1/4", color = Accent, fontSize = 11.sp)
            Text("  SNAP", color = Muted, fontSize = 10.sp)
        }
        Row(Modifier.fillMaxWidth().background(Panel)) {
            Box(Modifier.width(35.dp).height(27.dp))
            Row {
                (0..15).forEach { beat ->
                    Box(Modifier.width(23.dp).height(27.dp), contentAlignment = Alignment.Center) {
                        if (beat % 4 == 0) Text("${beat / 4 + 1}", color = Muted, fontSize = 9.sp)
                        else Text("·", color = Line, fontSize = 10.sp)
                    }
                }
            }
        }
        LazyColumn(Modifier.fillMaxWidth().weight(1f)) {
            items(pitches) { pitch ->
                val black = pitch % 12 in setOf(1, 3, 6, 8, 10)
                Row(
                    Modifier.fillMaxWidth().height(27.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(
                        Modifier.width(35.dp).fillMaxSize()
                            .background(if (black) Color(0xff15191f) else Panel)
                            .border(0.4.dp, Line),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(noteName(pitch), color = if (black) Muted else Ink, fontSize = 8.sp)
                    }
                    Row(Modifier.horizontalScroll(rememberScrollState())) {
                        (0..15).forEach { beat ->
                            val active = (pitch to beat) in notes
                            Box(
                                Modifier.width(23.dp).fillMaxSize()
                                    .background(
                                        when {
                                            active -> Accent
                                            beat % 4 == 0 -> Color(0xff202832)
                                            black -> Color(0xff151a20)
                                            else -> Bg
                                        }
                                    )
                                    .border(0.4.dp, Line)
                                    .clickable { onToggle(pitch, beat) }
                            )
                        }
                    }
                }
            }
        }
        Text(
            "${notes.size} notes · Tap grid to add or remove notes",
            color = Muted,
            fontSize = 10.sp,
            modifier = Modifier.padding(horizontal = 13.dp, vertical = 8.dp)
        )
    }
}

private fun noteName(pitch: Int): String {
    val names = listOf("C", "C♯", "D", "D♯", "E", "F", "F♯", "G", "G♯", "A", "A♯", "B")
    return names[pitch % 12] + (pitch / 12 - 1)
}

@Composable
private fun MixerEditor(
    tracks: List<TrackUi>,
    onVolume: (Int, Float) -> Unit
) {
    Column(Modifier.fillMaxWidth().padding(13.dp)) {
        Text("MIXER", color = Ink, fontSize = 12.sp, fontWeight = FontWeight.Bold)
        Text("Track level controls", color = Muted, fontSize = 10.sp, modifier = Modifier.padding(top = 3.dp, bottom = 10.dp))
        LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            items(tracks.size) { index ->
                val track = tracks[index]
                Column(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp))
                        .background(Panel).padding(12.dp)
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.size(8.dp).clip(RoundedCornerShape(2.dp)).background(track.colour))
                        Text(track.name, color = Ink, fontSize = 12.sp, modifier = Modifier.padding(start = 8.dp).weight(1f))
                        Text("${track.volume.toInt()} dB", color = Accent, fontSize = 10.sp)
                    }
                    Slider(
                        value = track.volume,
                        onValueChange = { onVolume(index, it) },
                        valueRange = -36f..6f
                    )
                }
            }
        }
    }
}

@Composable
private fun AutomationEditor(
    tracks: List<TrackUi>,
    selectedTrack: Int,
    onSelectTrack: (Int) -> Unit
) {
    Column(Modifier.fillMaxWidth().padding(13.dp)) {
        Text("AUTOMATION", color = Ink, fontSize = 12.sp, fontWeight = FontWeight.Bold)
        Text("Track gain lanes · automation editing is being connected to the engine", color = Muted, fontSize = 10.sp, modifier = Modifier.padding(top = 4.dp, bottom = 12.dp))
        tracks.forEachIndexed { index, track ->
            Row(
                Modifier.fillMaxWidth().padding(vertical = 5.dp)
                    .clip(RoundedCornerShape(7.dp))
                    .background(if (selectedTrack == index) Panel2 else Panel)
                    .clickable { onSelectTrack(index) }
                    .padding(12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(track.name, color = track.colour, fontSize = 11.sp, modifier = Modifier.width(80.dp))
                Box(Modifier.weight(1f).height(32.dp).background(Color(0xff15191f), RoundedCornerShape(4.dp))) {
                    Row(Modifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
                        (0..7).forEach { step ->
                            Box(
                                Modifier.weight(1f).fillMaxSize().border(0.4.dp, Line),
                                contentAlignment = Alignment.Center
                            ) {
                                Box(Modifier.size(5.dp).clip(RoundedCornerShape(10.dp)).background(Accent))
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun BrowserPanel(
    modifier: Modifier = Modifier,
    onClose: () -> Unit,
    onImportAudio: () -> Unit,
    onAddEffect: (String) -> Unit
) {
    Column(modifier.background(Panel).verticalScroll(rememberScrollState()).padding(12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("PROJECT", color = Ink, fontSize = 12.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
            SmallAction("IMPORT AUDIO", onImportAudio)
            Spacer(Modifier.width(6.dp))
            SmallAction("CLOSE", onClose)
        }
        Spacer(Modifier.height(10.dp))
        listOf(
            "INSTRUMENTS" to listOf("4 Oscillator", "Sampler"),
            "EFFECTS" to listOf("Equaliser", "Compressor", "Reverb", "Delay", "Chorus"),
            "SAMPLES" to listOf("My Sounds", "Recordings"),
            "PROJECT" to listOf("Current Session", "Autosaved Project")
        ).forEach { (heading, items) ->
            Text(heading, color = Accent, fontSize = 9.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 10.dp, bottom = 5.dp))
            items.forEach { item ->
                val effectName = if (heading == "EFFECTS") when (item) {
                    "Equaliser" -> "equaliser"
                    "Compressor" -> "compressor"
                    "Reverb" -> "reverb"
                    "Delay" -> "delay"
                    "Chorus" -> "chorus"
                    else -> null
                } else null
                Text(
                    "  ›  $item",
                    color = if (effectName != null) Ink else Muted,
                    fontSize = 12.sp,
                    modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp)
                        .clickable(enabled = effectName != null) {
                            effectName?.let(onAddEffect)
                        }
                )
            }
        }
    }
}

@Composable
private fun BottomStatusBar(ready: Boolean, trackCount: Int, bpm: Int) {
    Row(
        Modifier.fillMaxWidth().background(Panel).padding(horizontal = 12.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(Modifier.size(6.dp).clip(RoundedCornerShape(10.dp)).background(if (ready) Accent else Color(0xffff9b9b)))
        Text(if (ready) "ENGINE READY" else "STARTING ENGINE", color = Muted, fontSize = 9.sp, modifier = Modifier.padding(start = 7.dp))
        Spacer(Modifier.weight(1f))
        Text("$trackCount tracks   ·   $bpm BPM   ·   4/4", color = Muted, fontSize = 9.sp)
    }
}

@Composable
private fun SmallAction(
    label: String,
    onClick: () -> Unit,
    enabled: Boolean = true,
    active: Boolean = false
) {
    Box(
        Modifier.clip(RoundedCornerShape(5.dp))
            .background(if (active) Accent.copy(alpha = 0.18f) else Panel2)
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 9.dp, vertical = 7.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            label,
            color = when {
                !enabled -> Line
                active -> Accent
                else -> Ink
            },
            fontSize = 10.sp,
            fontWeight = FontWeight.Bold
        )
    }
}
