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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Notifications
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
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.adbguard.companion.GuardViewModel
import com.adbguard.companion.UiState
import com.adbguard.companion.data.AuditEntry
import com.adbguard.companion.data.AuditStatus
import com.adbguard.companion.data.CheckItem
import com.adbguard.companion.data.CheckState
import com.adbguard.companion.data.PendingRequest
import com.adbguard.companion.data.SystemIntents
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

private data class Tab(val label: String, val icon: ImageVector)

private val tabs = listOf(
    Tab("Préparation", Icons.Filled.CheckCircle),
    Tab("Déploiement", Icons.Filled.Build),
    Tab("Validation", Icons.Filled.Notifications),
    Tab("Journal", Icons.AutoMirrored.Filled.List),
)

private val OkColor = Color(0xFF2E7D32)
private val WarnColor = Color(0xFFE09F00)
private val Mono = FontFamily.Monospace

@Composable
fun GuardApp(
    vm: GuardViewModel,
    onPickFolder: () -> Unit,
    onLaunch: (Intent) -> Unit,
    onOpenTermux: () -> Unit,
) {
    val state by vm.state.collectAsState()
    var tab by rememberSaveable { mutableIntStateOf(0) }
    val snackbar = remember { SnackbarHostState() }

    LaunchedEffect(state.message) {
        state.message?.let {
            snackbar.showSnackbar(it)
            vm.consumeMessage()
        }
    }
    // Une nouvelle demande ouvre directement l'onglet Validation.
    LaunchedEffect(state.pending.size) {
        if (state.pending.isNotEmpty()) tab = 2
    }

    Scaffold(
        topBar = { TopAppBar(title = { Text("ADB Guard Companion") }) },
        snackbarHost = { SnackbarHost(snackbar) },
        bottomBar = {
            NavigationBar {
                tabs.forEachIndexed { i, t ->
                    NavigationBarItem(
                        selected = tab == i,
                        onClick = { tab = i },
                        icon = {
                            BadgedBox(badge = {
                                if (i == 2 && state.pending.isNotEmpty()) Badge { Text("${state.pending.size}") }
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
                0 -> PrepScreen(state, vm, onLaunch, onOpenTermux)
                1 -> DeployScreen(state, vm, onPickFolder)
                2 -> ValidationScreen(state, vm)
                else -> JournalScreen(state)
            }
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
                OutlinedButton(onClick = { onLaunch(SystemIntents.termuxAppDetails()) }, modifier = Modifier.fillMaxWidth()) {
                    Text("Paramètres de Termux (batterie)")
                }
                OutlinedButton(onClick = { onLaunch(SystemIntents.batteryOptimizationList()) }, modifier = Modifier.fillMaxWidth()) {
                    Text("Liste d'optimisation de la batterie")
                }
                Button(onClick = onOpenTermux, modifier = Modifier.fillMaxWidth()) { Text("Ouvrir Termux") }
                Text(
                    "Le débogage sans fil se trouve dans les options pour les développeurs. Aucune application " +
                        "ordinaire ne peut l'activer ni appairer ADB à votre place : ces étapes restent manuelles.",
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        }
        item { SectionTitle("Tester un port ADB local") }
        item {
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
    }
}

private fun termuxCommands(path: String?): String {
    val dir = path ?: "\$HOME/storage/shared/Documents/adb-guard"
    return """
        termux-setup-storage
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
private fun DeployScreen(state: UiState, vm: GuardViewModel, onPickFolder: () -> Unit) {
    var overwritePolicy by rememberSaveable { mutableStateOf(false) }
    val clipboard = LocalClipboardManager.current
    val commands = termuxCommands(state.termuxPath)

    Column(
        Modifier.verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        SectionTitle("Dossier partagé avec Termux")
        Text(state.folderLabel ?: "Aucun dossier choisi", fontFamily = Mono)
        if (state.hasFolder && state.termuxPath == null) {
            Text("Ce dossier n'est pas dans le stockage interne : Termux ne pourra pas y accéder via ~/storage/shared.",
                color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
        }
        Button(onClick = onPickFolder, modifier = Modifier.fillMaxWidth()) {
            Text(if (state.hasFolder) "Changer de dossier" else "Choisir un dossier (ex. Documents/adb-guard)")
        }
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

        SectionTitle("Étapes manuelles dans Termux")
        Text(
            "Les scripts du stockage partagé ne sont pas exécutables : la copie dans \$PREFIX/bin est obligatoire, " +
                "et à refaire après chaque mise à jour. Les ports viennent de l'écran Débogage sans fil.",
            style = MaterialTheme.typography.bodySmall,
        )
        Surface(tonalElevation = 2.dp, shape = MaterialTheme.shapes.small, modifier = Modifier.fillMaxWidth()) {
            Text(commands, fontFamily = Mono, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(12.dp))
        }
        OutlinedButton(onClick = { clipboard.setText(AnnotatedString(commands)) }, modifier = Modifier.fillMaxWidth()) {
            Text("Copier les commandes")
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
private fun ValidationScreen(state: UiState, vm: GuardViewModel) {
    var toApprove by remember { mutableStateOf<PendingRequest?>(null) }

    if (!state.hasFolder) {
        Text("Choisissez d'abord le dossier partagé (onglet Déploiement).", Modifier.padding(16.dp))
        return
    }
    if (state.pending.isEmpty()) {
        Text("Aucune demande en attente. Cette liste est actualisée toutes les 2 secondes tant que l'application est ouverte.",
            Modifier.padding(16.dp))
    } else {
        LazyColumn(contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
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
    }

    toApprove?.let { req ->
        AlertDialog(
            onDismissRequest = { toApprove = null },
            title = { Text("Exécuter cette commande ?") },
            text = { Text("adb ${req.command}", fontFamily = Mono) },
            confirmButton = { TextButton(onClick = { vm.respond(req.id, true); toApprove = null }) { Text("Approuver") } },
            dismissButton = { TextButton(onClick = { toApprove = null }) { Text("Annuler") } },
        )
    }
}

private enum class JournalFilter(val label: String) { ALL("Tout"), BLOCKED("Bloqués"), CONFIRM("Validations") }

@Composable
private fun auditColor(s: AuditStatus): Color = when (s) {
    AuditStatus.ALLOWED, AuditStatus.APPROVED -> OkColor
    AuditStatus.BLOCKED, AuditStatus.DENIED -> MaterialTheme.colorScheme.error
    AuditStatus.REQUIRE_CONFIRM, AuditStatus.CONFIRM_UI, AuditStatus.TIMEOUT -> WarnColor
    AuditStatus.UNKNOWN -> MaterialTheme.colorScheme.outline
}

@Composable
private fun JournalScreen(state: UiState) {
    var filter by rememberSaveable { mutableStateOf(JournalFilter.ALL) }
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
}
