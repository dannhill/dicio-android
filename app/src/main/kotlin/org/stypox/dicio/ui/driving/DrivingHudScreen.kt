package org.stypox.dicio.ui.driving

import android.app.Activity
import android.view.WindowManager
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Chat
import androidx.compose.material.icons.automirrored.filled.NoteAdd
import androidx.compose.material.icons.filled.Directions
import androidx.compose.material.icons.filled.FastForward
import androidx.compose.material.icons.filled.FastRewind
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.Headphones
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.RecordVoiceOver
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LargeFloatingActionButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import org.stypox.dicio.io.input.SttState

private val HudBg = Color(0xFF000000)
private val HudCard = Color(0xFF14181F)
private val HudAccent = Color(0xFF3DA9FC)
private val HudGreen = Color(0xFF2CB67D)
private val HudText = Color(0xFFF4F7FB)
private val HudMuted = Color(0xFF9BA4B5)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DrivingHudScreen(
    navigationIcon: @Composable () -> Unit,
    onOpenControlCenter: () -> Unit,
    viewModel: DrivingHudViewModel = hiltViewModel(),
) {
    // Keep screen awake while Driving HUD is visible
    val view = LocalView.current
    DisposableEffect(view) {
        val window = (view.context as? Activity)?.window
        window?.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        onDispose {
            window?.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
    }

    val nowPlaying by viewModel.nowPlaying.collectAsState()
    val sttState by viewModel.sttInputDevice.uiState.collectAsState()
    val log by viewModel.skillEvaluator.state.collectAsState()

    val lastInput = log.pendingQuestion?.userInput
        ?: log.interactions.lastOrNull()?.questionsAnswers?.lastOrNull()?.question.orEmpty()
    val sttLabel = when (sttState) {
        is SttState.Listening -> "Sto ascoltando..."
        is SttState.WaitingForResult -> "Elaboro..."
        is SttState.NotDownloaded -> "Scarica modello ASR"
        is SttState.Downloading -> "Download in corso..."
        is SttState.Unzipping -> "Estrazione..."
        is SttState.Loading -> "Carico modello..."
        else -> "Tocca per parlare"
    }

    Scaffold(
        containerColor = HudBg,
        topBar = {
            TopAppBar(
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = HudBg,
                    titleContentColor = HudText,
                    navigationIconContentColor = HudText,
                    actionIconContentColor = HudText,
                ),
                title = { Text("Modalità Guida", fontWeight = FontWeight.Bold) },
                navigationIcon = navigationIcon,
                actions = {
                    IconButton(onClick = onOpenControlCenter) {
                        Icon(Icons.Default.Tune, contentDescription = "Impostazioni Guida AI")
                    }
                },
            )
        },
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(HudBg)
                .padding(padding)
                .padding(horizontal = 16.dp)
                .verticalScroll(rememberScrollState()),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            // Now Playing Card
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(20.dp),
                colors = CardDefaults.cardColors(containerColor = HudCard),
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Text(
                        text = nowPlaying?.title?.ifBlank { "Riproduzione attiva" }
                            ?: "Nessun media attivo",
                        color = HudText,
                        fontSize = 19.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = nowPlaying?.artist?.ifBlank { "PipePipe / Media" }
                            ?: "Avvia le iscrizioni o un video",
                        color = HudMuted,
                        fontSize = 14.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Spacer(Modifier.height(12.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceEvenly,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        IconButton(onClick = viewModel::mediaPrev, modifier = Modifier.size(52.dp)) {
                            Icon(Icons.Default.SkipPrevious, "Precedente", tint = HudText, modifier = Modifier.size(32.dp))
                        }
                        IconButton(onClick = viewModel::mediaSeekBack, modifier = Modifier.size(52.dp)) {
                            Icon(Icons.Default.FastRewind, "-30s", tint = HudText, modifier = Modifier.size(32.dp))
                        }
                        Button(
                            onClick = viewModel::mediaTogglePlayPause,
                            shape = CircleShape,
                            colors = ButtonDefaults.buttonColors(containerColor = HudAccent),
                            modifier = Modifier.size(64.dp),
                        ) {
                            Icon(
                                imageVector = if (nowPlaying?.isPlaying == true) Icons.Default.Pause else Icons.Default.PlayArrow,
                                contentDescription = "Play/Pausa",
                                tint = Color.Black,
                                modifier = Modifier.size(36.dp),
                            )
                        }
                        IconButton(onClick = viewModel::mediaSeekForward, modifier = Modifier.size(52.dp)) {
                            Icon(Icons.Default.FastForward, "+30s", tint = HudText, modifier = Modifier.size(32.dp))
                        }
                        IconButton(onClick = viewModel::mediaNext, modifier = Modifier.size(52.dp)) {
                            Icon(Icons.Default.SkipNext, "Successivo", tint = HudText, modifier = Modifier.size(32.dp))
                        }
                    }
                }
            }

            // Giant Central Voice Button
            Box(
                modifier = Modifier.padding(vertical = 4.dp),
                contentAlignment = Alignment.Center,
            ) {
                LargeFloatingActionButton(
                    onClick = viewModel::onMicClick,
                    shape = CircleShape,
                    containerColor = if (sttState is SttState.Listening) HudGreen else HudAccent,
                    contentColor = Color.Black,
                    modifier = Modifier.size(116.dp),
                ) {
                    Icon(
                        imageVector = if (sttState is SttState.Listening) Icons.Default.GraphicEq else Icons.Default.Mic,
                        contentDescription = sttLabel,
                        modifier = Modifier.size(52.dp),
                    )
                }
            }
            Text(
                text = sttLabel,
                color = if (sttState is SttState.Listening) HudGreen else HudText,
                fontSize = 17.sp,
                fontWeight = FontWeight.Medium,
            )
            if (lastInput.isNotBlank()) {
                Text(
                    text = "«$lastInput»",
                    color = HudMuted,
                    fontSize = 14.sp,
                    textAlign = TextAlign.Center,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }

            // 6 Large Car-Friendly Quick Actions
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                    HudTile("Iscrizioni\nAudio", Icons.Default.Headphones, Modifier.weight(1f)) {
                        viewModel.runVoiceCommand("ascolta tutte le iscrizioni")
                    }
                    HudTile("Leggi\nFluffyChat", Icons.AutoMirrored.Filled.Chat, Modifier.weight(1f)) {
                        viewModel.runVoiceCommand("leggi i nuovi messaggi su fluffychat")
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                    HudTile("Vocale\nFluffyChat", Icons.Default.PlayArrow, Modifier.weight(1f)) {
                        viewModel.runVoiceCommand("riproduci il messaggio vocale su fluffychat")
                    }
                    HudTile("Naviga\na Casa", Icons.Default.Directions, Modifier.weight(1f)) {
                        viewModel.runVoiceCommand("portami a casa")
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                    HudTile("ChatGPT\nVoice", Icons.Default.RecordVoiceOver, Modifier.weight(1f)) {
                        viewModel.runVoiceCommand("apri chatgpt vocale")
                    }
                    HudTile("Leggi\nNote", Icons.AutoMirrored.Filled.NoteAdd, Modifier.weight(1f)) {
                        viewModel.runVoiceCommand("leggi le mie note")
                    }
                }
            }
            Spacer(Modifier.height(16.dp))
        }
    }
}

@Composable
private fun HudTile(
    label: String,
    icon: ImageVector,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    Button(
        onClick = onClick,
        shape = RoundedCornerShape(18.dp),
        colors = ButtonDefaults.buttonColors(
            containerColor = HudCard,
            contentColor = HudText,
        ),
        modifier = modifier.height(92.dp),
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Icon(icon, contentDescription = null, tint = HudAccent, modifier = Modifier.size(28.dp))
            Text(
                text = label,
                style = MaterialTheme.typography.titleSmall,
                color = HudText,
                textAlign = TextAlign.Center,
                lineHeight = 17.sp,
            )
        }
    }
}
