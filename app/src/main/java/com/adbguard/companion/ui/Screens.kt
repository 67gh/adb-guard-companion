@file:OptIn(ExperimentalMaterial3Api::class)

package com.adbguard.companion.ui

import android.content.Intent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Face
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.adbguard.companion.AgentRole
import com.adbguard.companion.EditorState
import com.adbguard.companion.LineKind
import com.adbguard.companion.LocalRequest
import com.adbguard.companion.GuardViewModel
import com.adbguard.companion.UiState
import com.adbguard.companion.data.AnthropicClient
import com.adbguard.companion.data.AuditEntry
import com.adbguard.companion.data.AuditStatus
import com.adbguard.companion.data.Backend
import com.adbguard.companion.data.CheckItem
import com.adbguard.companion.data.CheckState
import com.adbguard.companion.data.GuardParsers
import com.adbguard.companion.data.PolicyAction
import com.adbguard.companion.data.PendingRequest
import com.adbguard.companion.data.ScriptStatus
import com.adbguard.companion.data.SystemIntents
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

private enum class TabId(val label: String, val icon: ImageVector) {
    PREP("Accueil", Icons.Filled.CheckCircle),
    ASSISTANT("Assistant", Icons.Filled.Face),
    CONSOLE("Terminal", Icons.Filled.PlayArrow),
    VALIDATION("Demandes", Icons.Filled.Notifications),
    JOURNAL("Journal", Icons.AutoMirrored.Filled.List),
    SETTINGS("Réglages", Icons.Filled.Settings),
}

private val OkColor = Color(0xFF2E7D32)
private val WarnColor = Color(0xFFE09F00)
private val Mono = FontFamily.Monospace

/** Actions qui exigent l'activité (permissions, intents, service). */
class GuardActions(
    val pickFolder: () -> Unit,
    val launch: (Intent) -> Unit,
    val openTermux: () -> Unit,
    val installInTermux: () -> Unit,
    val pairInTermux: (pairPort: String, code: String, connectPort: String) -> Unit,
    val setWatch: (Boolean) -> Unit,
    val rootCheckInTermux: () -> Unit,
    val selftestInTermux: () -> Unit,
    val approve: (id: String) -> Unit,
    val authenticate: (onSuccess: () -> Unit) -> Unit,
    val shareText: (String) -> Unit,
)

@Composable
fun GuardApp(vm: GuardViewModel, actions: GuardActions) {
    val state by vm.state.collectAsState()
    var tab by rememberSaveable { mutableStateOf(TabId.PREP) }
    val visible = TabId.entries.filter {
        (it != TabId.CONSOLE || state.showConsole) && (it != TabId.VALIDATION || state.advanced)
    }
    val snackbar = remember { SnackbarHostState() }

    LaunchedEffect(state.message) {
        state.message?.let {
            snackbar.showSnackbar(it)
            vm.consumeMessage()
        }
    }
    // Un onglet masqué (console ou validation désactivées) ramène à la préparation.
    LaunchedEffect(visible) { if (tab !in visible) tab = TabId.PREP }
    // Une nouvelle demande d'un agent externe ouvre directement l'onglet Validation.
    LaunchedEffect(state.pending.size, state.focusRequestId) {
        if (state.advanced && (state.pending.isNotEmpty() || state.focusRequestId != null)) tab = TabId.VALIDATION
    }

    Scaffold(
        topBar = { TopAppBar(title = { Text("ADB Guard Companion") }) },
        snackbarHost = { SnackbarHost(snackbar) },
        bottomBar = {
            NavigationBar {
                visible.forEach { t ->
                    NavigationBarItem(
                        selected = tab == t,
                        onClick = { tab = t },
                        icon = {
                            BadgedBox(badge = {
                                if (t == TabId.VALIDATION && state.pending.isNotEmpty()) Badge { Text("${state.pending.size}") }
                            }) { Icon(t.icon, contentDescription = t.label) }
                        },
                        label = { Text(t.label) },
                    )
                }
            }
        },
    ) { padding ->
        Box(Modifier.padding(padding).fillMaxSize()) {
            when (tab) {
                TabId.PREP -> PrepScreen(state, vm, actions.launch, actions.openTermux)
                TabId.ASSISTANT -> AssistantScreen(state, vm)
                TabId.CONSOLE -> TerminalScreen(state, vm)
                TabId.VALIDATION -> ValidationScreen(state, vm, actions)
                TabId.JOURNAL -> JournalScreen(state, vm, actions.shareText)
                TabId.SETTINGS -> SettingsScreen(state, vm, actions)
            }
        }
    }
    state.editor?.let { EditorDialog(it, vm) }
    state.localRequest?.let { LocalRequestDialog(it, vm, actions) }
}

@Composable
private fun EditorDialog(editor: EditorState, vm: GuardViewModel) {
    val blocking = editor.issues.any { it.blocking }
    AlertDialog(
        onDismissRequest = { vm.closeEditor() },
        title = { Text(editor.name) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = editor.text,
                    onValueChange = { vm.updateEditor(it) },
                    textStyle = MaterialTheme.typography.bodySmall.copy(fontFamily = Mono),
                    modifier = Modifier.fillMaxWidth().heightIn(min = 240.dp, max = 420.dp),
                )
                editor.issues.take(6).forEach { issue ->
                    Text(
                        "Ligne ${issue.line} : ${issue.message}",
                        color = if (issue.blocking) MaterialTheme.colorScheme.error else WarnColor,
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
            }
        },
        confirmButton = { TextButton(onClick = { vm.saveEditor() }, enabled = !blocking) { Text("Enregistrer") } },
        dismissButton = { TextButton(onClick = { vm.closeEditor() }) { Text("Annuler") } },
    )
}

@Composable
private fun CommandBlock(commands: String, copyLabel: String = "Copier les commandes") {
    val clipboard = LocalClipboardManager.current
    Surface(tonalElevation = 2.dp, shape = MaterialTheme.shapes.small, modifier = Modifier.fillMaxWidth()) {
        Text(commands, fontFamily = Mono, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(12.dp))
    }
    OutlinedButton(onClick = { clipboard.setText(AnnotatedString(commands)) }, modifier = Modifier.fillMaxWidth()) {
        Text(copyLabel)
    }
}

@Composable
private fun StatusLine(status: ScriptStatus?, none: String) {
    Text(
        when {
            status == null -> none
            status.ok -> "Dernier résultat : ${status.detail} (${status.date})"
            else -> "Dernier résultat : ${status.detail} (${status.date})"
        },
        color = when {
            status == null -> MaterialTheme.colorScheme.onSurfaceVariant
            status.ok -> OkColor
            else -> MaterialTheme.colorScheme.error
        },
        style = MaterialTheme.typography.bodySmall,
    )
}

@Composable
private fun ModeRow(title: String, detail: String, selected: Boolean, onSelect: () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
        RadioButton(selected = selected, onClick = onSelect)
        Column(Modifier.weight(1f)) {
            Text(title, fontWeight = FontWeight.SemiBold)
            Text(detail, style = MaterialTheme.typography.bodySmall)
        }
    }
}

@Composable
private fun OverlayButton(onLaunch: (Intent) -> Unit) {
    OutlinedButton(onClick = { onLaunch(SystemIntents.termuxOverlay()) }, modifier = Modifier.fillMaxWidth()) {
        Text("Autoriser Termux à s'afficher par-dessus")
    }
}

@Composable
private fun FirstStepsCard(rootMode: Boolean, onLaunch: (Intent) -> Unit, onOpenTermux: () -> Unit) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Premiers pas : prérequis Termux", style = MaterialTheme.typography.titleMedium)
            Text(TermuxSetup.EXPLANATION, style = MaterialTheme.typography.bodySmall)
            Text("1. Coller ces commandes dans Termux", fontWeight = FontWeight.SemiBold)
            CommandBlock(TermuxSetup.PREREQUISITES, "Copier les prérequis")
            Button(onClick = onOpenTermux, modifier = Modifier.fillMaxWidth()) { Text("Ouvrir Termux pour les coller") }
            if (rootMode) {
                Text("Mode root : accordez aussi le root à Termux dans KernelSU, Magisk ou APatch, " +
                    "puis lancez le test root (onglet Déploiement).", style = MaterialTheme.typography.bodySmall)
            }
            Text("2. Affichage au premier plan", fontWeight = FontWeight.SemiBold)
            Text(TermuxSetup.OVERLAY_EXPLANATION, style = MaterialTheme.typography.bodySmall)
            OverlayButton(onLaunch)
        }
    }
}

@Composable
private fun SectionTitle(text: String) {
    Text(text, style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = 8.dp))
}

@Composable
private fun stateColor(s: CheckState): Color = when (s) {
    CheckState.OK -> OkColor
    CheckState.WARN -> WarnColor
    CheckState.FAIL -> MaterialTheme.colorScheme.error
    CheckState.UNKNOWN -> MaterialTheme.colorScheme.outline
}

@Composable
private fun CheckRow(item: CheckItem) {
    Card(Modifier.fillMaxWidth()) {
        Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
            val symbol = when (item.state) {
                CheckState.OK -> "✓"; CheckState.WARN -> "!"; CheckState.FAIL -> "✗"; CheckState.UNKNOWN -> "?"
            }
            Text(symbol, color = stateColor(item.state), fontWeight = FontWeight.Bold,
                style = MaterialTheme.typography.titleLarge, modifier = Modifier.width(32.dp))
            Column {
                Text(item.title, fontWeight = FontWeight.SemiBold)
                Text(item.detail, style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}

@Composable
private fun PrepScreen(state: UiState, vm: GuardViewModel, onLaunch: (Intent) -> Unit, onOpenTermux: () -> Unit) {
    var port by rememberSaveable { mutableStateOf("") }
    LazyColumn(contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        item { EnvironmentCard(state, vm) }
        item { SetupCard(state, vm) }
        if (state.advanced) item { FirstStepsCard(state.backend == Backend.ROOT, onLaunch, onOpenTermux) }
        item {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("État de l'environnement", style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                TextButton(onClick = { vm.refreshChecks() }) { Text("Actualiser") }
            }
        }
        items(state.checks) { CheckRow(it) }
        item { SectionTitle("Raccourcis système") }
        item {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                OutlinedButton(onClick = { onLaunch(SystemIntents.developerOptions()) }, modifier = Modifier.fillMaxWidth()) {
                    Text("Options pour les développeurs")
                }
                OutlinedButton(onClick = { onLaunch(SystemIntents.wifiSettings()) }, modifier = Modifier.fillMaxWidth()) {
                    Text("Réglages Wi-Fi")
                }
                OutlinedButton(onClick = { onLaunch(SystemIntents.batteryOptimizationList()) }, modifier = Modifier.fillMaxWidth()) {
                    Text("Liste d'optimisation de la batterie")
                }
                if (state.advanced) {
                    OutlinedButton(onClick = { onLaunch(SystemIntents.termuxAppDetails()) }, modifier = Modifier.fillMaxWidth()) {
                        Text("Paramètres de Termux (batterie)")
                    }
                    Button(onClick = onOpenTermux, modifier = Modifier.fillMaxWidth()) { Text("Ouvrir Termux") }
                    Text(
                        "Le débogage sans fil se trouve dans les options pour les développeurs. Aucune application " +
                            "ordinaire ne peut l'activer ni appairer ADB à votre place : ces étapes restent manuelles.",
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
            }
        }
        if (state.advanced) item { SectionTitle("Tester un port ADB local") }
        if (state.advanced) item {
            Row(verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(
                    value = port,
                    onValueChange = { v -> port = v.filter(Char::isDigit).take(5) },
                    label = { Text("Port") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier.weight(1f),
                )
                Spacer(Modifier.width(8.dp))
                Button(onClick = { vm.testPort(port) }) { Text("Tester") }
            }
        }
        state.portResult?.let { r -> item { Text(r, style = MaterialTheme.typography.bodySmall) } }
        item { AboutCard() }
    }
}

@Composable
private fun SetupCard(state: UiState, vm: GuardViewModel) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Configuration rapide (root)", style = MaterialTheme.typography.titleMedium)
            Text(
                "Pour exécuter des commandes en tant que root (KernelSU, Magisk ou APatch). " +
                    "Appuyez, puis acceptez la demande du gestionnaire root.",
                style = MaterialTheme.typography.bodySmall,
            )
            Button(onClick = { vm.autoSetupRoot() }, enabled = !state.busy, modifier = Modifier.fillMaxWidth()) {
                Text(if (state.busy) "Test en cours…" else "Détecter le root et configurer")
            }
            state.rootCheck?.let { rc ->
                Text(
                    if (rc.root) "Root accordé (${rc.date})" else "Root refusé ou absent (${rc.date})",
                    color = if (rc.root) OkColor else MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        }
    }
}

@Composable
private fun SwitchRow(title: String, detail: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.weight(1f)) {
            Text(title, fontWeight = FontWeight.SemiBold)
            Text(detail, style = MaterialTheme.typography.bodySmall)
        }
        Switch(checked = checked, onCheckedChange = onChange)
    }
}

@Composable
private fun TerminalScreen(state: UiState, vm: GuardViewModel) {
    var input by rememberSaveable { mutableStateOf("") }
    val history = remember { mutableStateListOf<String>() }
    var historyIndex by remember { mutableIntStateOf(-1) }
    val listState = rememberLazyListState()
    val hasPartial = state.terminalPartial.isNotEmpty()

    LaunchedEffect(state.provisioned) { vm.ensureShell() }
    LaunchedEffect(state.consoleLines.size, state.terminalPartial) {
        val last = state.consoleLines.size + (if (hasPartial) 1 else 0) - 1
        if (last >= 0) listState.scrollToItem(last)
    }
    val send = {
        val line = input
        if (line.isNotBlank()) {
            history.add(line)
            historyIndex = -1
            vm.sendToShell(line)
        }
        input = ""
    }

    Column(Modifier.fillMaxSize()) {
        if (!state.provisioned) {
            Text(
                if (state.provisioning) "Installation de l'environnement en cours…"
                else "Environnement non installé : onglet Préparation > Réparer / réinstaller.",
                modifier = Modifier.padding(12.dp),
            )
        }
        LazyColumn(
            state = listState,
            modifier = Modifier.weight(1f).fillMaxWidth(),
            contentPadding = PaddingValues(12.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            items(state.consoleLines) { line ->
                Text(
                    if (line.kind == LineKind.INPUT) "$ ${line.text}" else line.text,
                    fontFamily = Mono,
                    style = MaterialTheme.typography.bodySmall,
                    fontWeight = if (line.kind == LineKind.INPUT) FontWeight.Bold else FontWeight.Normal,
                    color = when (line.kind) {
                        LineKind.ERROR -> MaterialTheme.colorScheme.error
                        LineKind.INFO -> MaterialTheme.colorScheme.outline
                        else -> MaterialTheme.colorScheme.onSurface
                    },
                )
            }
            if (hasPartial) item { Text(state.terminalPartial, fontFamily = Mono, style = MaterialTheme.typography.bodySmall) }
        }
        Row(Modifier.padding(horizontal = 8.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            TextButton(onClick = {
                if (history.isNotEmpty()) {
                    historyIndex = if (historyIndex < 0) history.size - 1 else maxOf(0, historyIndex - 1)
                    input = history[historyIndex]
                }
            }) { Text("↑") }
            TextButton(onClick = {
                if (history.isNotEmpty() && historyIndex >= 0) {
                    historyIndex++
                    if (historyIndex >= history.size) { historyIndex = -1; input = "" } else input = history[historyIndex]
                }
            }) { Text("↓") }
            TextButton(onClick = { vm.restartShell() }) { Text("Redémarrer") }
            TextButton(onClick = { vm.clearConsole() }) { Text("Effacer") }
        }
        Row(Modifier.padding(start = 8.dp, end = 8.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(
                value = input,
                onValueChange = { input = it },
                label = { Text("Commande") },
                singleLine = true,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                keyboardActions = KeyboardActions(onSend = { send() }),
                modifier = Modifier.weight(1f),
            )
            Spacer(Modifier.width(8.dp))
            Button(onClick = { send() }, enabled = input.isNotBlank() && state.provisioned) { Text("Envoyer") }
        }
    }
}

/** Validation d'une commande venue du terminal (ou de n'importe quel onglet). */
@Composable
private fun LocalRequestDialog(req: LocalRequest, vm: GuardViewModel, actions: GuardActions) {
    AlertDialog(
        onDismissRequest = { vm.resolveLocalRequest(false) },
        title = { Text(if (req.action == PolicyAction.CONFIRM_UI) "Action sur l'interface" else "Commande sensible") },
        text = { Text("adb ${req.command}", fontFamily = Mono) },
        confirmButton = {
            TextButton(onClick = { actions.authenticate { vm.resolveLocalRequest(true) } }) { Text("Approuver") }
        },
        dismissButton = { TextButton(onClick = { vm.resolveLocalRequest(false) }) { Text("Refuser") } },
    )
}

@Composable
private fun EnvironmentCard(state: UiState, vm: GuardViewModel) {
    var confirmReset by remember { mutableStateOf(false) }
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("Environnement du terminal", style = MaterialTheme.typography.titleMedium)
            Text(
                when {
                    state.provisioning -> "Installation en cours…"
                    state.provisioned -> "Installé et vérifié. S'installe seul au premier démarrage et après une mise à jour."
                    else -> "Non installé ou incomplet."
                },
                color = if (state.provisioned) OkColor else MaterialTheme.colorScheme.error,
                style = MaterialTheme.typography.bodySmall,
            )
            state.provisionSteps.forEach { step ->
                Text(
                    "${if (step.ok) "✓" else "✗"} ${step.name} : ${step.detail}",
                    color = if (step.ok) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.bodySmall,
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = { vm.provision(false) }, enabled = !state.provisioning, modifier = Modifier.weight(1f)) {
                    Text("Réparer / réinstaller")
                }
                OutlinedButton(onClick = { confirmReset = true }, enabled = !state.provisioning, modifier = Modifier.weight(1f)) {
                    Text("Réinitialiser")
                }
            }
        }
    }
    if (confirmReset) {
        AlertDialog(
            onDismissRequest = { confirmReset = false },
            title = { Text("Réinitialiser l'environnement ?") },
            text = { Text("La politique et la mémoire de l'agent reviennent aux versions par défaut. Vos autres fichiers sont conservés.") },
            confirmButton = { TextButton(onClick = { vm.provision(true); confirmReset = false }) { Text("Réinitialiser") } },
            dismissButton = { TextButton(onClick = { confirmReset = false }) { Text("Annuler") } },
        )
    }
}

@Composable
private fun AssistantSetup(state: UiState, vm: GuardViewModel) {
    var key by remember { mutableStateOf("") }
    var consent by rememberSaveable { mutableStateOf(state.agentConsent) }
    Column(
        Modifier.verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text("Assistant IA intégré", style = MaterialTheme.typography.titleLarge)
        Text(
            "Décrivez une tâche en français ; l'assistant (Claude) lit l'écran et agit sur le téléphone. " +
                "Chaque commande suit votre politique : les actions sensibles attendent votre validation.",
            style = MaterialTheme.typography.bodyMedium,
        )
        Text("Il faut une clé API Anthropic (facturation à l'usage, à votre compte). Elle est chiffrée par le " +
            "Keystore d'Android et n'est jamais affichée ni journalisée.", style = MaterialTheme.typography.bodySmall)
        OutlinedTextField(
            value = key,
            onValueChange = { key = it.filter { c -> !c.isWhitespace() } },
            label = { Text("Clé API") },
            singleLine = true,
            visualTransformation = PasswordVisualTransformation(),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
            modifier = Modifier.fillMaxWidth(),
        )
        Row(verticalAlignment = Alignment.CenterVertically) {
            Checkbox(checked = consent, onCheckedChange = { consent = it })
            Text(
                "J'accepte que les messages, les sorties de commandes et le contenu lu à l'écran (qui peut contenir " +
                    "des données personnelles) soient envoyés à l'API d'Anthropic.",
                style = MaterialTheme.typography.bodySmall,
            )
        }
        Button(onClick = { vm.saveApiKey(key, consent); key = "" }, enabled = key.isNotBlank() && consent,
            modifier = Modifier.fillMaxWidth()) { Text("Enregistrer la clé") }
    }
}

@Composable
private fun AssistantScreen(state: UiState, vm: GuardViewModel) {
    if (!state.apiKeySet) return AssistantSetup(state, vm)
    var input by rememberSaveable { mutableStateOf("") }
    var menu by remember { mutableStateOf(false) }
    val listState = rememberLazyListState()
    LaunchedEffect(state.agentMessages.size) {
        if (state.agentMessages.isNotEmpty()) listState.scrollToItem(state.agentMessages.size - 1)
    }
    val send = { vm.askAgent(input); input = "" }

    Column(Modifier.fillMaxSize()) {
        Row(Modifier.padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("Modèle", style = MaterialTheme.typography.labelMedium)
            Spacer(Modifier.width(8.dp))
            AnthropicClient.MODELS.forEach { (id, label) ->
                FilterChip(
                    selected = state.agentModel == id,
                    onClick = { vm.setAgentModel(id) },
                    label = { Text(label.substringBefore(' ')) },
                    modifier = Modifier.padding(end = 4.dp),
                )
            }
            Spacer(Modifier.weight(1f))
            TextButton(onClick = { menu = true }) { Text("⋮") }
        }
        if (!state.apiKeySet || state.backend != Backend.ROOT) {
            Text("Mode root requis pour agir sur le téléphone (Accueil > Détecter le root).",
                color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.padding(horizontal = 12.dp))
        } else if (state.backend == Backend.ROOT && state.agentMessages.isEmpty()) {
            Text("Exemples : « Ouvre les réglages Wi-Fi et dis-moi à quel réseau je suis connecté », " +
                "« Règle la luminosité au minimum ».", style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.padding(12.dp))
        }
        LazyColumn(
            state = listState,
            modifier = Modifier.weight(1f).fillMaxWidth(),
            contentPadding = PaddingValues(12.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            items(state.agentMessages) { m ->
                when (m.role) {
                    AgentRole.USER -> Text("Vous : ${m.text}", fontWeight = FontWeight.SemiBold)
                    AgentRole.ASSISTANT -> Text(m.text)
                    AgentRole.TOOL -> Text("▸ ${m.text}", fontFamily = Mono, style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.primary)
                    AgentRole.OUTPUT -> Text(m.text, fontFamily = Mono, style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.outline)
                    AgentRole.ERROR -> Text(m.text, fontFamily = Mono, style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error)
                }
            }
            if (state.agentBusy) item { Text("…", style = MaterialTheme.typography.titleMedium) }
        }
        Row(Modifier.padding(start = 8.dp, end = 8.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(
                value = input,
                onValueChange = { input = it },
                label = { Text("Votre demande") },
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                keyboardActions = KeyboardActions(onSend = { send() }),
                maxLines = 3,
                modifier = Modifier.weight(1f),
            )
            Spacer(Modifier.width(8.dp))
            if (state.agentBusy) {
                OutlinedButton(onClick = { vm.stopAgent() }) { Text("Stop") }
            } else {
                Button(onClick = { send() }, enabled = input.isNotBlank()) { Text("Envoyer") }
            }
        }
    }
    if (menu) {
        AlertDialog(
            onDismissRequest = { menu = false },
            title = { Text("Assistant") },
            text = { Text("Nouvelle conversation efface l'historique. Retirer la clé la supprime de l'appareil.") },
            confirmButton = { TextButton(onClick = { vm.resetAgent(); menu = false }) { Text("Nouvelle conversation") } },
            dismissButton = { TextButton(onClick = { vm.clearApiKey(); menu = false }) { Text("Retirer la clé") } },
        )
    }
}

@Composable
private fun AboutCard() {
    val context = LocalContext.current
    val version = remember {
        runCatching { context.packageManager.getPackageInfo(context.packageName, 0).versionName }.getOrNull() ?: "?"
    }
    Card(Modifier.fillMaxWidth().padding(top = 8.dp)) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("À propos", style = MaterialTheme.typography.titleMedium)
            Text("ADB Guard Companion $version", fontWeight = FontWeight.SemiBold)
            Text(
                "Assistant IA, terminal et validation humaine pour piloter l'appareil par su (mode root), ou tableau de bord " +
                    "d'un agent local dans Termux (ADB sans fil en 127.0.0.1 ou su).",
                style = MaterialTheme.typography.bodySmall,
            )
            Text("Ordre d'installation", fontWeight = FontWeight.SemiBold)
            Text(
                "L'environnement s'installe seul au premier démarrage. Avec le root : « Détecter le root et configurer », puis l'onglet Terminal : adb-guard shell …\n" +
                    "Avec un agent dans Termux : activer le Mode avancé dans Réglages et suivre les étapes 1 à 5.",
                style = MaterialTheme.typography.bodySmall,
            )
            Text("Limites", fontWeight = FontWeight.SemiBold)
            Text(
                "adb-guard protège contre les erreurs d'un agent coopératif, pas contre un programme malveillant : " +
                    "tout processus Termux peut appeler adb ou su directement. Avec le dossier partagé, le journal est " +
                    "en clair dans le stockage. La console intégrée n'accepte que le mode root : en mode ADB, " +
                    "l'application ne peut pas lancer adb elle-même.",
                style = MaterialTheme.typography.bodySmall,
            )
        }
    }
}

private fun termuxCommands(path: String?, backend: Backend): String {
    val dir = path ?: "\$HOME/storage/shared/Documents/adb-guard"
    if (backend == Backend.ROOT) {
        return TermuxSetup.PREREQUISITES + "\n" + """
            cp "$dir/adb-guard.sh" "${'$'}PREFIX/bin/adb-guard"
            chmod 700 "${'$'}PREFIX/bin/adb-guard"
            echo "export ADB_GUARD_DIR=\"$dir\"" >> ~/.bashrc
            bash "$dir/termux-root-check.sh" "$dir"
            adb-guard shell id
        """.trimIndent()
    }
    return TermuxSetup.PREREQUISITES + "\n" + """
        pkg install android-tools
        export ADB_GUARD_DIR="$dir"
        echo "export ADB_GUARD_DIR=\"$dir\"" >> ~/.bashrc
        cp "${'$'}ADB_GUARD_DIR/adb-guard.sh" "${'$'}PREFIX/bin/adb-guard"
        chmod +x "${'$'}PREFIX/bin/adb-guard"
        adb pair 127.0.0.1:<PORT_ASSOCIATION>
        adb connect 127.0.0.1:<PORT>
        adb-guard devices
    """.trimIndent()
}

@Composable
private fun SettingsScreen(state: UiState, vm: GuardViewModel, actions: GuardActions) {
    var overwritePolicy by rememberSaveable { mutableStateOf(false) }
    var pairPort by rememberSaveable { mutableStateOf("") }
    var connectPort by rememberSaveable { mutableStateOf("") }
    // Le code d'association n'est ni sauvegardé ni conservé après l'envoi.
    var code by remember { mutableStateOf("") }
    val commands = termuxCommands(state.termuxPath, state.backend)
    val rootMode = state.backend == Backend.ROOT
    val canUseTermux = state.termuxAbsolutePath != null
    val digits = { v: String, max: Int -> v.filter(Char::isDigit).take(max) }

    Column(
        Modifier.verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        SectionTitle("Mode d'exécution")
        ModeRow("ADB sans fil (127.0.0.1)", "Sans root. Exige le débogage sans fil, un appairage et Termux.",
            !rootMode) { vm.setBackend(Backend.ADB) }
        ModeRow("Root (su : KernelSU, Magisk, APatch)", "Sans débogage sans fil ni Termux : l'application exécute via su.",
            rootMode) { vm.setBackend(Backend.ROOT) }
        if (rootMode) {
            Text("Utilisateur des commandes :", fontWeight = FontWeight.SemiBold)
            ModeRow("Utilisateur shell (uid 2000) — recommandé", "Mêmes droits qu'adb shell : input, screencap, pm…",
                state.rootUid != 0) { vm.setRootUid(2000) }
            ModeRow("Root complet (uid 0)", "Tous les droits sur l'appareil. À n'utiliser que si su ne gère pas l'uid 2000.",
                state.rootUid == 0) { vm.setRootUid(0) }
            Text(
                "Le root sert uniquement à exécuter les commandes validées par la politique (console intégrée " +
                    "ou agent dans Termux). Commandes traduites : shell, exec-out, devices, get-state, et en plus " +
                    "push, pull, install côté Termux ; les autres renvoient une erreur « non pris en charge ».",
                style = MaterialTheme.typography.bodySmall,
            )
        }

        SectionTitle("Politique")
        Text("Règles qui autorisent, bloquent ou soumettent à validation chaque commande.",
            style = MaterialTheme.typography.bodySmall)
        OutlinedButton(onClick = { vm.openEditor(GuardViewModel.POLICY) }, modifier = Modifier.fillMaxWidth()) {
            Text("Modifier la politique")
        }

        SectionTitle("Options")
        SwitchRow("Terminal intégré", "Affiche l'onglet Terminal (shell Android + commande adb-guard)",
            state.showConsole) { vm.setShowConsole(it) }
        SwitchRow("Mode avancé : agent dans Termux",
            "Dossier partagé, installation dans Termux, appairage ADB, validation des demandes d'un agent externe",
            state.advanced) { vm.setAdvanced(it) }

        if (state.advanced) {
        SectionTitle("1. Dossier partagé avec Termux")
        Text(state.folderLabel ?: "Aucun dossier choisi", fontFamily = Mono)
        if (state.hasFolder && state.termuxPath == null) {
            Text("Ce dossier n'est pas dans le stockage interne : Termux ne pourra pas y accéder via ~/storage/shared.",
                color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
        }
        Button(onClick = actions.pickFolder, modifier = Modifier.fillMaxWidth()) {
            Text(if (state.hasFolder) "Changer de dossier" else "Choisir un dossier (ex. Documents/adb-guard)")
        }

        SectionTitle("2. Fichiers")
        Row(verticalAlignment = Alignment.CenterVertically) {
            Checkbox(checked = overwritePolicy, onCheckedChange = { overwritePolicy = it })
            Text("Remplacer policy.conf par la version par défaut")
        }
        Button(
            onClick = { vm.deploy(overwritePolicy) },
            enabled = state.hasFolder && !state.busy,
            modifier = Modifier.fillMaxWidth(),
        ) { Text("Déployer / mettre à jour les fichiers") }
        state.deployLog.forEach { Text("• $it", style = MaterialTheme.typography.bodySmall) }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = { vm.openEditor(GuardViewModel.POLICY) }, enabled = state.hasFolder,
                modifier = Modifier.weight(1f)) { Text("Politique") }
            OutlinedButton(onClick = { vm.openEditor(GuardViewModel.MEMORY) }, enabled = state.hasFolder,
                modifier = Modifier.weight(1f)) { Text("Mémoire agent") }
        }

        SectionTitle("3. Installation dans Termux")
        Text(TermuxSetup.EXPLANATION, style = MaterialTheme.typography.bodySmall)
        CommandBlock(TermuxSetup.PREREQUISITES, "Copier les prérequis")
        Text(TermuxSetup.OVERLAY_EXPLANATION, style = MaterialTheme.typography.bodySmall)
        OverlayButton(actions.launch)
        Text(
            "Ensuite, acceptez la permission « Exécuter des commandes dans Termux ». La sortie s'affiche dans Termux.",
            style = MaterialTheme.typography.bodySmall,
        )
        Button(onClick = actions.installInTermux, enabled = canUseTermux, modifier = Modifier.fillMaxWidth()) {
            Text("Installer / mettre à jour adb-guard dans Termux")
        }
        StatusLine(state.installStatus, "Aucune installation enregistrée. Après le bouton, Termux affiche le résultat " +
            "et attend Entrée ; revenez ici pour le voir.")

        if (rootMode) {
            SectionTitle("4. Vérification du root")
            Text("Lance su -c id dans Termux et enregistre le résultat. Acceptez la demande du gestionnaire root.",
                style = MaterialTheme.typography.bodySmall)
            Button(onClick = actions.rootCheckInTermux, enabled = canUseTermux, modifier = Modifier.fillMaxWidth()) {
                Text("Tester le root dans Termux")
            }
            val rc = state.rootCheck
            Text(
                when {
                    rc == null -> "Pas encore testé. Revenez sur l'onglet Préparation après le test pour voir le résultat."
                    !rc.root -> "Échec du ${rc.date} : ${rc.detail}"
                    rc.shellUid -> "Root accordé, uid 2000 pris en charge (${rc.date})."
                    else -> "Root accordé, mais su ne gère pas l'uid 2000 : choisissez « Root complet »."
                },
                style = MaterialTheme.typography.bodySmall,
            )
        }
        if (!rootMode) {
            SectionTitle("4. Appairage ADB sans fil")
            Text(
                "Ouvrez Débogage sans fil > « Associer l'appareil avec un code » en écran partagé, " +
                    "puis recopiez le port et le code. Le port de connexion est celui de l'écran principal.",
                style = MaterialTheme.typography.bodySmall,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(pairPort, { pairPort = digits(it, 5) }, label = { Text("Port assoc.") }, singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), modifier = Modifier.weight(1f))
                OutlinedTextField(code, { code = digits(it, 6) }, label = { Text("Code") }, singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword), modifier = Modifier.weight(1f))
            }
            OutlinedTextField(connectPort, { connectPort = digits(it, 5) }, label = { Text("Port de connexion") }, singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), modifier = Modifier.fillMaxWidth())
            val pairReady = (pairPort.isNotEmpty() && code.length == 6) || (pairPort.isEmpty() && connectPort.isNotEmpty())
            Button(
                onClick = { actions.pairInTermux(pairPort, code, connectPort); code = "" },
                enabled = canUseTermux && pairReady,
                modifier = Modifier.fillMaxWidth(),
            ) { Text(if (pairPort.isEmpty()) "Connecter" else "Appairer et connecter") }
            StatusLine(state.pairStatus, "Aucun appairage enregistré.")
        }

        SectionTitle("5. Auto-test de bout en bout")
        Text(
            "Lance dans Termux « adb-guard devices » puis une commande soumise à validation : " +
                "approuvez-la (ou refusez-la) ici quand elle apparaît.",
            style = MaterialTheme.typography.bodySmall,
        )
        Button(onClick = actions.selftestInTermux, enabled = canUseTermux, modifier = Modifier.fillMaxWidth()) {
            Text("Lancer l'auto-test")
        }
        StatusLine(state.selftestStatus, "Auto-test jamais lancé.")

        SectionTitle("Commandes manuelles (alternative)")
        CommandBlock(commands)
        }
    }
}

private val timeFormat: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm:ss").withZone(ZoneId.systemDefault())

private fun expiryText(req: PendingRequest): String =
    runCatching { "expire à " + timeFormat.format(Instant.parse(req.created).plusSeconds(req.timeoutSeconds.toLong())) }
        .getOrDefault("créée ${req.created}")

private fun statusLabel(s: AuditStatus): String = when (s) {
    AuditStatus.CONFIRM_UI -> "Action sur l'interface"
    AuditStatus.REQUIRE_CONFIRM -> "Commande sensible"
    else -> s.name
}

@Composable
private fun ValidationScreen(state: UiState, vm: GuardViewModel, actions: GuardActions) {
    var toApprove by remember { mutableStateOf<PendingRequest?>(null) }

    // Ouverture depuis une notification : confirmation explicite de la demande ciblée.
    LaunchedEffect(state.focusRequestId, state.pending) {
        val id = state.focusRequestId ?: return@LaunchedEffect
        val req = state.pending.firstOrNull { it.id == id }
        if (req != null) {
            toApprove = req
            vm.clearFocus()
        }
    }

    if (!state.hasFolder) {
        Text("Choisissez d'abord le dossier partagé (onglet Déploiement).", Modifier.padding(16.dp))
        return
    }
    LazyColumn(contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        item {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Surveillance en arrière-plan", fontWeight = FontWeight.SemiBold)
                    Text("Notification pour chaque demande, même application fermée",
                        style = MaterialTheme.typography.bodySmall)
                }
                Switch(checked = state.watchEnabled, onCheckedChange = actions.setWatch)
            }
        }
        item {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Authentification pour approuver", fontWeight = FontWeight.SemiBold)
                    Text("Empreinte, visage ou code de l'appareil avant chaque approbation",
                        style = MaterialTheme.typography.bodySmall)
                }
                Switch(checked = state.requireAuth, onCheckedChange = { vm.setRequireAuth(it) })
            }
        }
        item {
            Column {
                Text("Délai de validation", fontWeight = FontWeight.SemiBold)
                Text("Sans réponse dans ce délai, la commande est refusée (écrit dans guard.conf).",
                    style = MaterialTheme.typography.bodySmall)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    GuardParsers.TIMEOUT_CHOICES.forEach { t ->
                        FilterChip(
                            selected = state.timeoutSeconds == t,
                            onClick = { vm.setTimeout(t) },
                            label = { Text(if (t < 60) "${t}s" else "${t / 60}min") },
                        )
                    }
                }
            }
        }
        if (state.pending.isEmpty()) {
            item { Text("Aucune demande en attente.") }
        }
        items(state.pending, key = { it.id }) { req ->
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(statusLabel(req.status), fontWeight = FontWeight.Bold, color = WarnColor)
                    Text("adb ${req.command}", fontFamily = Mono)
                    Text(expiryText(req), style = MaterialTheme.typography.bodySmall)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = { vm.respond(req.id, false) }, modifier = Modifier.weight(1f)) { Text("Refuser") }
                        Button(onClick = { toApprove = req }, modifier = Modifier.weight(1f)) { Text("Approuver…") }
                    }
                }
            }
        }
    }

    toApprove?.let { req ->
        AlertDialog(
            onDismissRequest = { toApprove = null },
            title = { Text("Exécuter cette commande ?") },
            text = { Text("adb ${req.command}", fontFamily = Mono) },
            confirmButton = { TextButton(onClick = { actions.approve(req.id); toApprove = null }) { Text("Approuver") } },
            dismissButton = { TextButton(onClick = { toApprove = null }) { Text("Annuler") } },
        )
    }
}

private enum class JournalFilter(val label: String) { ALL("Tout"), BLOCKED("Bloqués"), CONFIRM("Validations") }

@Composable
private fun auditColor(s: AuditStatus): Color = when (s) {
    AuditStatus.ALLOWED, AuditStatus.APPROVED -> OkColor
    AuditStatus.BLOCKED, AuditStatus.DENIED -> MaterialTheme.colorScheme.error
    AuditStatus.REQUIRE_CONFIRM, AuditStatus.CONFIRM_UI, AuditStatus.TIMEOUT, AuditStatus.UNSUPPORTED -> WarnColor
    AuditStatus.UNKNOWN -> MaterialTheme.colorScheme.outline
}

/** Journal au format d'origine (tabulations), du plus ancien au plus récent. */
private fun exportText(entries: List<AuditEntry>): String =
    entries.asReversed().joinToString("\n") { "${it.timestamp}\t${it.rawStatus}\t${it.id}\tadb ${it.command}" }

@Composable
private fun JournalScreen(state: UiState, vm: GuardViewModel, shareText: (String) -> Unit) {
    var filter by rememberSaveable { mutableStateOf(JournalFilter.ALL) }
    var confirmClear by remember { mutableStateOf(false) }
    val entries: List<AuditEntry> = when (filter) {
        JournalFilter.ALL -> state.audit
        JournalFilter.BLOCKED -> state.audit.filter { it.status == AuditStatus.BLOCKED || it.status == AuditStatus.DENIED }
        JournalFilter.CONFIRM -> state.audit.filter {
            it.status in setOf(AuditStatus.REQUIRE_CONFIRM, AuditStatus.CONFIRM_UI, AuditStatus.APPROVED, AuditStatus.DENIED, AuditStatus.TIMEOUT)
        }
    }
    LazyColumn(contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                JournalFilter.entries.forEach { f ->
                    FilterChip(selected = filter == f, onClick = { filter = f }, label = { Text(f.label) })
                }
            }
        }
        item {
            val allowed = state.audit.count { it.status == AuditStatus.ALLOWED || it.status == AuditStatus.APPROVED }
            val blocked = state.audit.count { it.status == AuditStatus.BLOCKED || it.status == AuditStatus.DENIED }
            val asked = state.audit.count { it.status == AuditStatus.REQUIRE_CONFIRM || it.status == AuditStatus.CONFIRM_UI }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("$allowed exécutées · $blocked bloquées/refusées · $asked demandes",
                    style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
                TextButton(onClick = { shareText(exportText(entries)) }, enabled = entries.isNotEmpty()) { Text("Exporter") }
                TextButton(onClick = { confirmClear = true }, enabled = state.audit.isNotEmpty()) { Text("Vider") }
            }
        }
        if (entries.isEmpty()) item { Text("Aucune entrée.") }
        items(entries) { e ->
            Column(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
                Row {
                    Text(e.rawStatus, color = auditColor(e.status), fontWeight = FontWeight.Bold,
                        style = MaterialTheme.typography.labelMedium, modifier = Modifier.weight(1f))
                    Text(e.timestamp, style = MaterialTheme.typography.labelSmall)
                }
                Text("adb ${e.command}", fontFamily = Mono, style = MaterialTheme.typography.bodySmall)
            }
        }
    }
    if (confirmClear) {
        AlertDialog(
            onDismissRequest = { confirmClear = false },
            title = { Text("Vider le journal ?") },
            text = { Text("audit.log sera effacé définitivement.") },
            confirmButton = { TextButton(onClick = { vm.clearAudit(); confirmClear = false }) { Text("Vider") } },
            dismissButton = { TextButton(onClick = { confirmClear = false }) { Text("Annuler") } },
        )
    }
}
