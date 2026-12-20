package eu.privatregnskap.app.ui.aiimport

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.media.projection.MediaProjectionManager
import android.provider.Settings
import eu.privatregnskap.app.capture.ScreenCaptureService
import androidx.compose.material3.AlertDialog
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import android.graphics.BitmapFactory
import android.graphics.Bitmap
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import eu.privatregnskap.app.data.network.dto.AiImportRow
import eu.privatregnskap.app.data.repository.Screenshot
import eu.privatregnskap.app.ui.transactions.formatAmount
import eu.privatregnskap.app.ui.transactions.formatDate
import java.io.ByteArrayOutputStream

private val SERVER_IMAGE_TYPES = setOf("image/jpeg", "image/png", "image/webp", "image/gif")

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AiImportScreen(
    innerPadding: PaddingValues,
    onBack: () -> Unit,
    onImported: () -> Unit,
    viewModel: AiImportViewModel = hiltViewModel()
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val context = LocalContext.current

    val pickImages = rememberLauncherForActivityResult(
        ActivityResultContracts.PickMultipleVisualMedia(MAX_SCREENSHOTS)
    ) { uris: List<Uri> ->
        val shots = uris.mapIndexedNotNull { i, uri -> readScreenshot(context, uri, i) }
        if (shots.isNotEmpty()) viewModel.addScreenshots(shots)
    }

    // Reading the screen: Android's consent first, then the floating button
    // over the bank app, and this app out of the way so the bank can be opened
    val startCapture = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        val data = result.data
        if (result.resultCode == Activity.RESULT_OK && data != null) {
            ScreenCaptureService.start(context, result.resultCode, data)
            context.findActivity()?.moveTaskToBack(true)
        }
    }
    var askOverlay by remember { mutableStateOf(false) }
    val onReadScreen: () -> Unit = {
        if (!Settings.canDrawOverlays(context)) {
            askOverlay = true
        } else {
            val manager = context.getSystemService(MediaProjectionManager::class.java)
            startCapture.launch(manager.createScreenCaptureIntent())
        }
    }
    if (askOverlay) {
        AlertDialog(
            onDismissRequest = { askOverlay = false },
            title = { Text("Knapp over andre apper") },
            text = {
                Text(
                    "For å lese skjermen mens mobilbanken er åpen, viser appen en liten knapp " +
                        "over andre apper. Gi Privatregnskap lov til det på neste side, og kom " +
                        "så tilbake hit."
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    askOverlay = false
                    context.startActivity(
                        Intent(
                            Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                            Uri.parse("package:${context.packageName}")
                        )
                    )
                }) { Text("Åpne innstillinger") }
            },
            dismissButton = { TextButton(onClick = { askOverlay = false }) { Text("Avbryt") } }
        )
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Importer med AI") },
                navigationIcon = {
                    IconButton(onClick = {
                        if (state.step == AiImportStep.REVIEW) viewModel.back() else onBack()
                    }) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Tilbake")
                    }
                }
            )
        }
    ) { scaffoldPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(scaffoldPadding)
                .padding(bottom = innerPadding.calculateBottomPadding())
        ) {
            when (state.step) {
                AiImportStep.INPUT -> InputStep(
                    state = state,
                    viewModel = viewModel,
                    onPickImages = {
                        pickImages.launch(
                            PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                        )
                    },
                    onReadScreen = onReadScreen
                )
                AiImportStep.REVIEW -> ReviewStep(state, viewModel)
                AiImportStep.DONE -> DoneStep(state, onImported)
            }

            if (state.isLoading) {
                // On a card of its own: over the form the text ran into the text behind it
                Surface(
                    modifier = Modifier.align(Alignment.Center).padding(32.dp),
                    shape = MaterialTheme.shapes.large,
                    color = MaterialTheme.colorScheme.surface,
                    tonalElevation = 6.dp,
                    shadowElevation = 6.dp
                ) {
                    Column(
                        modifier = Modifier.padding(horizontal = 24.dp, vertical = 20.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        CircularProgressIndicator()
                        if (state.step == AiImportStep.INPUT) {
                            Spacer(modifier = Modifier.height(12.dp))
                            Text(
                                "Tolker, dette kan ta et halvt minutt",
                                style = MaterialTheme.typography.bodyMedium
                            )
                        }
                    }
                }
            }
        }
    }
}

/**
 * The picked image as bytes the server takes. Screenshots are PNG or JPEG
 * already; anything else (HEIC from the camera) is re-encoded as JPEG.
 */
private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}

internal fun readScreenshot(context: Context, uri: Uri, index: Int): Screenshot? = runCatching {
    val resolver = context.contentResolver
    val bytes = resolver.openInputStream(uri)?.use { it.readBytes() } ?: return null
    val mime = resolver.getType(uri)?.lowercase() ?: "image/jpeg"
    if (mime in SERVER_IMAGE_TYPES) {
        Screenshot("skjermbilde-${index + 1}.${mime.substringAfter('/')}", mime, bytes)
    } else {
        val bitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.size) ?: return null
        val out = ByteArrayOutputStream()
        bitmap.compress(Bitmap.CompressFormat.JPEG, 90, out)
        Screenshot("skjermbilde-${index + 1}.jpeg", "image/jpeg", out.toByteArray())
    }
}.getOrNull()

@Composable
private fun InputStep(
    state: AiImportUiState,
    viewModel: AiImportViewModel,
    onPickImages: () -> Unit,
    onReadScreen: () -> Unit
) {
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(bottom = 32.dp)
    ) {
        item {
            Text(
                text = "Ta skjermbilder av transaksjonslisten i nettbanken eller mobilbanken, " +
                    "eller lim inn radene fra bankens Excel-eksport. Reserverte transaksjoner " +
                    "tas ikke med, og det som allerede ligger på kontoen blir markert som " +
                    "duplikat. Ingenting lagres før du har sett over listen.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(16.dp)
            )
        }

        item { SectionTitle("Konto") }
        if (state.bankAccounts.isEmpty() && !state.isLoading) {
            item {
                Text(
                    text = "Dette regnskapet har ingen bankkontoer ennå. Opprett en først " +
                        "på nettsiden, under Bankkontoer.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.padding(horizontal = 16.dp)
                )
            }
        }
        item {
            Row(
                modifier = Modifier
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                state.bankAccounts.forEach { account ->
                    FilterChip(
                        selected = state.selectedBankAccountId == account.id,
                        onClick = { viewModel.setBankAccount(account.id) },
                        label = { Text(account.name, maxLines = 1) }
                    )
                }
            }
        }

        item {
            SectionTitle("Skjermbilder")
            Row(
                modifier = Modifier.padding(horizontal = 16.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                OutlinedButton(
                    onClick = onPickImages,
                    enabled = state.screenshotNames.size < MAX_SCREENSHOTS
                ) { Text("Velg skjermbilder") }
                Spacer(modifier = Modifier.width(12.dp))
                val count = state.screenshotNames.size
                Text(
                    text = when (count) {
                        0 -> "Ingen valgt"
                        1 -> "1 skjermbilde"
                        else -> "$count skjermbilder"
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                if (count > 0) {
                    TextButton(onClick = { viewModel.clearScreenshots() }) { Text("Fjern") }
                }
            }
            OutlinedButton(
                onClick = onReadScreen,
                enabled = state.screenshotNames.size < MAX_SCREENSHOTS,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp)
            ) { Text("Les fra skjermen") }
            Text(
                text = "Les fra skjermen: Appen legger seg bak, og en knapp vises over andre " +
                    "apper. Åpne mobilbanken, trykk «Les skjerm» for hvert bilde og «Ferdig» " +
                    "til slutt. Bildene lagres ikke på telefonen.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp)
            )
            Text(
                text = "Bildene kan overlappe; rader som går igjen telles én gang.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp)
            )
        }

        item {
            SectionTitle("Tekst (valgfritt)")
            OutlinedTextField(
                value = state.text,
                onValueChange = { viewModel.setText(it) },
                placeholder = { Text("Lim inn rader fra Excel eller nettbanken") },
                textStyle = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 120.dp)
                    .padding(horizontal = 16.dp)
            )
        }

        item {
            state.error?.let { ErrorText(it) }
            Button(
                onClick = { viewModel.read() },
                enabled = state.canRead,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(16.dp)
            ) { Text("Tolk") }
        }
    }
}

@Composable
private fun ReviewStep(state: AiImportUiState, viewModel: AiImportViewModel) {
    val preview = state.preview ?: return
    val rows = preview.transactions
    val tally = { status: String -> rows.count { it.status == status } }

    Column(modifier = Modifier.fillMaxSize()) {
        LazyColumn(
            modifier = Modifier.weight(1f),
            contentPadding = PaddingValues(bottom = 16.dp)
        ) {
            item {
                Column(modifier = Modifier.padding(16.dp)) {
                    Text(
                        text = "${preview.account.number} ${preview.account.name}",
                        style = MaterialTheme.typography.titleSmall
                    )
                    Text(
                        text = "${tally("new")} nye, ${tally("possible")} mulige duplikater, " +
                            "${tally("duplicate")} finnes allerede, ${tally("reserved")} reserverte" +
                            (if (tally("check") > 0) ", ${tally("check")} må sjekkes. " else ". ") +
                            "Minus er penger ut, pluss er penger inn.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    preview.notes?.takeIf { it.isNotBlank() }?.let {
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            text = it,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
                HorizontalDivider()
            }
            if (rows.isEmpty()) {
                item {
                    Text(
                        "Fant ingen transaksjoner.",
                        modifier = Modifier.padding(16.dp)
                    )
                }
            }
            itemsIndexed(rows) { index, row ->
                RowItem(
                    row = row,
                    checked = index in state.chosen,
                    onToggle = { viewModel.toggle(index) }
                )
                HorizontalDivider()
            }
        }

        state.error?.let { ErrorText(it) }
        Button(
            onClick = { viewModel.save() },
            enabled = state.canSave,
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp)
        ) {
            Text(
                if (state.chosen.isEmpty()) "Ingen valgt"
                else "Importer ${state.chosen.size} som kladd"
            )
        }
    }
}

@Composable
private fun RowItem(row: AiImportRow, checked: Boolean, onToggle: () -> Unit) {
    val reserved = row.status == "reserved"
    val amount = (row.amount.toDoubleOrNull() ?: 0.0) * if (row.direction == "in") 1 else -1
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onToggle)
            .padding(end = 16.dp, top = 4.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Checkbox(checked = checked, onCheckedChange = { onToggle() })
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = row.description,
                style = MaterialTheme.typography.bodyMedium,
                color = if (reserved) MaterialTheme.colorScheme.onSurfaceVariant
                else MaterialTheme.colorScheme.onSurface,
                maxLines = 2
            )
            Text(
                text = formatDate(row.date),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            row.match?.let {
                Text(
                    text = "Ligner: ${formatDate(it.date)} ${it.description}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1
                )
            }
        }
        Column(horizontalAlignment = Alignment.End) {
            Text(
                text = formatAmount(amount),
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Medium,
                color = if (reserved) MaterialTheme.colorScheme.onSurfaceVariant
                else MaterialTheme.colorScheme.onSurface
            )
            row.foreignAmount?.let {
                Text(
                    text = it,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            StatusBadge(row.status)
        }
    }
}

@Composable
private fun StatusBadge(status: String) {
    val (text, color) = when (status) {
        "new" -> "Ny" to MaterialTheme.colorScheme.primaryContainer
        "possible" -> "Mulig duplikat" to MaterialTheme.colorScheme.tertiaryContainer
        "duplicate" -> "Finnes" to MaterialTheme.colorScheme.surfaceVariant
        "reserved" -> "Reservert" to MaterialTheme.colorScheme.surfaceVariant
        "check" -> "Sjekk beløpet" to MaterialTheme.colorScheme.errorContainer
        else -> status to Color.Transparent
    }
    Surface(shape = MaterialTheme.shapes.extraSmall, color = color) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelSmall,
            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
        )
    }
}

@Composable
private fun DoneStep(state: AiImportUiState, onImported: () -> Unit) {
    val result = state.result
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Text(
            text = "${result?.imported ?: 0} transaksjoner importert",
            style = MaterialTheme.typography.titleMedium,
            textAlign = TextAlign.Center
        )
        if ((result?.duplicates ?: 0) > 0) {
            Spacer(modifier = Modifier.height(8.dp))
            Text(
                text = "${result?.duplicates} fantes allerede og ble hoppet over",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center
            )
        }
        Spacer(modifier = Modifier.height(16.dp))
        Text(
            text = "Transaksjonene ligger nå i posteringskøen.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center
        )
        Spacer(modifier = Modifier.height(24.dp))
        Button(onClick = onImported) { Text("Til posteringskøen") }
    }
}

@Composable
private fun SectionTitle(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 4.dp)
    )
}

@Composable
private fun ErrorText(message: String) {
    Text(
        text = message,
        color = MaterialTheme.colorScheme.error,
        modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)
    )
}
