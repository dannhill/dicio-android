package org.stypox.dicio.ui.driving

import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.LifecycleResumeEffect
import org.stypox.dicio.ai.BACKEND_AUTO
import org.stypox.dicio.ai.BACKEND_KEV
import org.stypox.dicio.ai.BACKEND_OPENAI
import org.stypox.dicio.ai.DEFAULT_LOCAL_LLM_URL
import org.stypox.dicio.io.speech.TtsModelState
import org.stypox.dicio.util.ShareUtils

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DrivingControlCenterScreen(
    navigationIcon: @Composable () -> Unit,
    viewModel: DrivingControlCenterViewModel = hiltViewModel(),
) {
    val context = LocalContext.current
    LifecycleResumeEffect(Unit) {
        viewModel.refreshStatus()
        onPauseOrDispose {}
    }

    val settings by viewModel.settingsState.collectAsState()
    val ttsState by viewModel.ttsModelState.collectAsState()
    val llmStatus by viewModel.llmTestStatus.collectAsState()
    val perms by viewModel.permStatus.collectAsState()
    val places by viewModel.savedPlaces.collectAsState()
    val aliases by viewModel.aliases.collectAsState()
    val hotwords by viewModel.hotwordsPreview.collectAsState()
    val notes by viewModel.notes.collectAsState()
    val uiDump by viewModel.uiDump.collectAsState()

    var llmUrlInput by remember(settings.localLlmUrl) {
        mutableStateOf(settings.localLlmUrl.ifBlank { DEFAULT_LOCAL_LLM_URL })
    }
    var llmModelInput by remember(settings.localLlmModel) {
        mutableStateOf(settings.localLlmModel)
    }
    var newPlaceAlias by remember { mutableStateOf("") }
    var newPlaceAddress by remember { mutableStateOf("") }
    var newAliasFrom by remember { mutableStateOf("") }
    var newAliasTo by remember { mutableStateOf("") }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Guida AI, Modelli & Diagnostica") },
                navigationIcon = navigationIcon,
            )
        },
    ) { padding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            // 1. Piper Neural TTS & Cache
            item {
                SectionCard("Sintesi Vocale Neurale (Piper IT)") {
                    val stateText = when (val s = ttsState) {
                        TtsModelState.NotDownloaded -> "Non scaricato (~21 MB). In uso Android TTS fallback."
                        is TtsModelState.Downloading -> "Download in corso (${s.progress.currentBytes / 1_000_000} MB)..."
                        is TtsModelState.Extracting -> "Estrazione modello..."
                        TtsModelState.Loading -> "Caricamento modello Piper..."
                        TtsModelState.Ready -> "Pronto (o Android TTS attivo nelle impostazioni)"
                        is TtsModelState.Error -> "Errore: ${s.message}"
                    }
                    Text(stateText, style = MaterialTheme.typography.bodyMedium)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(onClick = viewModel::downloadTtsModel) {
                            Text("Scarica Piper")
                        }
                        OutlinedButton(onClick = viewModel::testTtsVoice) {
                            Text("Prova Voce")
                        }
                    }
                    SwitchRow(
                        label = "Cache frasi brevi (<15 ms)",
                        checked = !settings.disableTtsPhraseCache,
                        onCheckedChange = viewModel::setTtsPhraseCacheEnabled,
                    )
                }
            }

            // 2. Local LLM / Kev Pilot
            item {
                SectionCard("Pilota AI Locale (Kev / llama-server)") {
                    SwitchRow(
                        label = "Abilita fallback LLM & Pilota app",
                        checked = settings.localLlmEnabled,
                        onCheckedChange = viewModel::setLocalLlmEnabled,
                    )
                    Text(
                        "Solo loopback (127.0.0.1 / localhost). Sicurezza HTTPS preservata per tutto il resto.",
                        style = MaterialTheme.typography.bodySmall,
                    )
                    OutlinedTextField(
                        value = llmUrlInput,
                        onValueChange = {
                            llmUrlInput = it
                            viewModel.setLocalLlmUrl(it)
                        },
                        label = { Text("URL server locale") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    OutlinedTextField(
                        value = llmModelInput,
                        onValueChange = {
                            llmModelInput = it
                            viewModel.setLocalLlmModel(it)
                        },
                        label = { Text("Nome modello (opzionale, per OpenAI API)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    val currentBackend = settings.localLlmBackend.ifBlank { BACKEND_AUTO }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf(
                            BACKEND_AUTO to "Auto",
                            BACKEND_KEV to "Kev",
                            BACKEND_OPENAI to "OpenAI",
                        ).forEach { (id, label) ->
                            FilterChip(
                                selected = currentBackend == id,
                                onClick = { viewModel.setLocalLlmBackend(id) },
                                label = { Text(label) },
                            )
                        }
                    }
                    val steps = settings.localLlmMaxSteps.takeIf { it in 1..10 } ?: 4
                    Text("Passaggi max pilota: $steps", style = MaterialTheme.typography.bodySmall)
                    Slider(
                        value = steps.toFloat(),
                        onValueChange = { viewModel.setLocalLlmMaxSteps(it.toInt()) },
                        valueRange = 1f..8f,
                        steps = 6,
                    )
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Button(onClick = viewModel::testLocalLlm) {
                            Text("Test Connessione")
                        }
                        if (llmStatus != null) {
                            Text(llmStatus!!, style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
            }

            // 3. GrapheneOS Permissions & UI Diagnostics
            item {
                SectionCard("Permessi GrapheneOS & Diagnostica UI") {
                    PermRow("Accessibilità attiva", perms.accessibilityConnected || perms.accessibilityEnabledInSettings)
                    PermRow("Accesso Notifiche", perms.notificationListenerEnabled)
                    PermRow("Batteria senza restrizioni", perms.batteryUnrestricted)
                    Text(
                        "Su GrapheneOS/Android 13+, se l'interruttore Accessibilità è disattivato: Impostazioni → App → Dicio → ⋮ → Consenti impostazioni con restrizioni.",
                        style = MaterialTheme.typography.bodySmall,
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = {
                            context.startActivity(
                                Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)
                                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                            )
                        }) { Text("Accessibilità") }
                        OutlinedButton(onClick = {
                            context.startActivity(
                                Intent("android.settings.ACTION_NOTIFICATION_LISTENER_SETTINGS")
                                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                            )
                        }) { Text("Notifiche") }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = {
                            runCatching {
                                context.startActivity(
                                    Intent(
                                        Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                                        Uri.parse("package:${context.packageName}"),
                                    ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                )
                            }
                        }) { Text("Batteria") }
                        Button(onClick = viewModel::captureUiTree) {
                            Text("Cattura Albero UI")
                        }
                    }
                    if (uiDump != null) {
                        Text(uiDump!!.take(600), style = MaterialTheme.typography.bodySmall)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            TextButton(onClick = { ShareUtils.copyToClipboard(context, uiDump!!) }) {
                                Text("Copia")
                            }
                            TextButton(onClick = { ShareUtils.shareText(context, "Dicio UI Tree", uiDump!!) }) {
                                Text("Condividi")
                            }
                        }
                    }
                }
            }

            // 4. Saved Places
            item {
                SectionCard("Luoghi Salvati (Google Maps)") {
                    places.forEach { (alias, addr) ->
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text("$alias → $addr", modifier = Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                            IconButton(onClick = { viewModel.removePlace(alias) }) {
                                Icon(Icons.Default.Delete, contentDescription = "Elimina")
                            }
                        }
                    }
                    OutlinedTextField(
                        value = newPlaceAlias,
                        onValueChange = { newPlaceAlias = it },
                        label = { Text("Nome (es. casa, lavoro)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    OutlinedTextField(
                        value = newPlaceAddress,
                        onValueChange = { newPlaceAddress = it },
                        label = { Text("Indirizzo") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Button(onClick = {
                        viewModel.addPlace(newPlaceAlias, newPlaceAddress)
                        newPlaceAlias = ""
                        newPlaceAddress = ""
                    }) { Text("Salva Luogo") }
                }
            }

            // 5. Adaptive Voice Memory
            item {
                SectionCard("Memoria Vocale Adattiva & Hotwords") {
                    SwitchRow(
                        label = "Adattamento automatico e hotword Parakeet",
                        checked = !settings.disableAdaptiveVoiceMemory,
                        onCheckedChange = viewModel::setAdaptiveMemoryEnabled,
                    )
                    aliases.forEach { (from, to) ->
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text("«$from» → «$to»", modifier = Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                            IconButton(onClick = { viewModel.removeAlias(from) }) {
                                Icon(Icons.Default.Delete, contentDescription = "Elimina")
                            }
                        }
                    }
                    OutlinedTextField(
                        value = newAliasFrom,
                        onValueChange = { newAliasFrom = it },
                        label = { Text("Quando dico (errato)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    OutlinedTextField(
                        value = newAliasTo,
                        onValueChange = { newAliasTo = it },
                        label = { Text("Intendi (corretto)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Button(onClick = {
                        viewModel.addAlias(newAliasFrom, newAliasTo)
                        newAliasFrom = ""
                        newAliasTo = ""
                    }) { Text("Aggiungi Correzione") }
                    Text(
                        "Hotwords attive: ${hotwords.replace('/', '·')}",
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
            }

            // 6. Driving Notes
            item {
                SectionCard("Note di Guida") {
                    if (notes.isEmpty()) {
                        Text("Nessuna nota salvata.", style = MaterialTheme.typography.bodyMedium)
                    } else {
                        notes.forEach { note ->
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(note.text, modifier = Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                                IconButton(onClick = { viewModel.deleteNote(note.id) }) {
                                    Icon(Icons.Default.Delete, contentDescription = "Elimina nota")
                                }
                            }
                        }
                        TextButton(onClick = viewModel::clearNotes) {
                            Text("Svuota tutte le note")
                        }
                    }
                }
            }

            item { Spacer(Modifier.height(24.dp)) }
        }
    }
}

@Composable
private fun SectionCard(title: String, content: @Composable () -> Unit) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            content()
        }
    }
}

@Composable
private fun SwitchRow(label: String, checked: Boolean, onCheckedChange: (Boolean) -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, modifier = Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}

@Composable
private fun PermRow(label: String, ok: Boolean) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Icon(
            imageVector = if (ok) Icons.Default.CheckCircle else Icons.Default.Warning,
            contentDescription = null,
            tint = if (ok) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error,
        )
        Text(label, style = MaterialTheme.typography.bodyMedium)
    }
}
