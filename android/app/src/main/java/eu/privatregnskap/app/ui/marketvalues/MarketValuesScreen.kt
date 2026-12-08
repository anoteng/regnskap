package eu.privatregnskap.app.ui.marketvalues

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import eu.privatregnskap.app.data.network.dto.MarketValueAccount
import eu.privatregnskap.app.ui.aiimport.readScreenshot
import eu.privatregnskap.app.ui.transactions.formatAmount
import eu.privatregnskap.app.ui.transactions.formatDate

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MarketValuesScreen(
    innerPadding: PaddingValues,
    onBack: () -> Unit,
    onDone: () -> Unit,
    viewModel: MarketValuesViewModel = hiltViewModel()
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val context = LocalContext.current

    val pickImages = rememberLauncherForActivityResult(
        ActivityResultContracts.PickMultipleVisualMedia(MAX_MARKET_SCREENSHOTS)
    ) { uris: List<Uri> ->
        val shots = uris.mapIndexedNotNull { i, uri -> readScreenshot(context, uri, i) }
        if (shots.isNotEmpty()) viewModel.addScreenshots(shots)
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Oppdater investeringer") },
                navigationIcon = {
                    IconButton(onClick = {
                        if (state.step == MarketValueStep.REVIEW) viewModel.back() else onBack()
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
                MarketValueStep.INPUT -> InputStep(state, viewModel) {
                    pickImages.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                }
                MarketValueStep.REVIEW -> ReviewStep(state, viewModel)
                MarketValueStep.DONE -> DoneStep(state, onDone)
            }
            if (state.isLoading) {
                Column(
                    modifier = Modifier.align(Alignment.Center),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    CircularProgressIndicator()
                    if (state.step == MarketValueStep.INPUT) {
                        Spacer(modifier = Modifier.height(8.dp))
                        Text("Leser verdiene, dette kan ta litt tid", style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
        }
    }
}

@Composable
private fun InputStep(state: MarketValuesUiState, viewModel: MarketValuesViewModel, onPickImages: () -> Unit) {
    Column(modifier = Modifier.fillMaxSize().padding(16.dp)) {
        Text(
            text = "Ta skjermbilder av kontooversikten i Kron, Nordnet eller en annen app, der hver " +
                "konto står med verdien sin. AI-en leser verdiene, og du kobler hver konto til en " +
                "konto i regnskapet. Koblingene huskes til neste gang. Ingenting lagres før du har " +
                "sett over listen.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Spacer(modifier = Modifier.height(16.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            OutlinedButton(
                onClick = onPickImages,
                enabled = state.screenshotNames.size < MAX_MARKET_SCREENSHOTS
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
        state.error?.let { ErrorText(it) }
        Button(
            onClick = { viewModel.read() },
            enabled = state.canRead,
            modifier = Modifier.fillMaxWidth().padding(top = 16.dp)
        ) { Text("Les verdier") }
    }
}

@Composable
private fun ReviewStep(state: MarketValuesUiState, viewModel: MarketValuesViewModel) {
    val preview = state.preview ?: return
    var picking by remember { mutableStateOf<Int?>(null) }

    LazyColumn(modifier = Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 32.dp)) {
        item {
            Text(
                text = "Verdier per ${formatDate(preview.asOf)}. Kontoer uten kobling er ikke krysset av; " +
                    "trykk på kontoen for å velge.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(16.dp)
            )
            preview.notes?.takeIf { it.isNotBlank() }?.let {
                Text(
                    text = it,
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp)
                )
            }
        }
        if (preview.rows.isEmpty()) {
            item { ErrorText("Fant ingen kontoer med verdi på skjermbildene.") }
        }
        itemsIndexed(preview.rows) { index, row ->
            val account = state.account(state.links[index])
            val value = row.value.toDoubleOrNull() ?: 0.0
            Card(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                elevation = CardDefaults.cardElevation(defaultElevation = 1.dp)
            ) {
                Row(modifier = Modifier.padding(8.dp), verticalAlignment = Alignment.Top) {
                    Checkbox(
                        checked = index in state.chosen,
                        onCheckedChange = { viewModel.toggle(index) },
                        enabled = account != null
                    )
                    Column(modifier = Modifier.weight(1f).padding(top = 4.dp)) {
                        Row {
                            Text(
                                text = listOf(row.provider, row.name).filter { it.isNotBlank() }.joinToString(" · "),
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.Medium,
                                modifier = Modifier.weight(1f)
                            )
                            Text(formatAmount(value), style = MaterialTheme.typography.bodyMedium)
                        }
                        Text(
                            text = account?.let { "${it.number} ${it.name}" } ?: "Velg konto i regnskapet",
                            style = MaterialTheme.typography.bodySmall,
                            color = if (account != null) MaterialTheme.colorScheme.primary
                            else MaterialTheme.colorScheme.error,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.clickable { picking = index }.padding(vertical = 4.dp)
                        )
                        account?.let {
                            val book = it.bookValue.toDoubleOrNull() ?: 0.0
                            val change = value - book
                            val sign = if (change > 0) "+" else ""
                            Text(
                                text = "Bokført ${formatAmount(book)} · endring $sign${formatAmount(change)}" +
                                    (it.lastValued?.let { d -> " · sist regulert ${formatDate(d)}" } ?: ""),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }
        }
        item {
            state.error?.let { ErrorText(it) }
            val count = state.chosen.size
            Button(
                onClick = { viewModel.save() },
                enabled = state.canSave,
                modifier = Modifier.fillMaxWidth().padding(16.dp)
            ) { Text(if (count == 1) "Oppdater 1 konto" else "Oppdater $count kontoer") }
        }
    }

    picking?.let { index ->
        AccountPicker(
            accounts = preview.accounts,
            linkedElsewhere = state.links.filterKeys { it != index }.values.filterNotNull().toSet(),
            onPick = { id ->
                viewModel.link(index, id)
                picking = null
            },
            onDismiss = { picking = null }
        )
    }
}

@Composable
private fun AccountPicker(
    accounts: List<MarketValueAccount>,
    linkedElsewhere: Set<Int>,
    onPick: (Int?) -> Unit,
    onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Velg konto") },
        text = {
            LazyColumn {
                item {
                    Text(
                        "Ingen kobling",
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.fillMaxWidth().clickable { onPick(null) }.padding(vertical = 10.dp)
                    )
                    HorizontalDivider()
                }
                items(accounts, key = { it.id }) { account ->
                    Column(
                        modifier = Modifier.fillMaxWidth().clickable { onPick(account.id) }.padding(vertical = 8.dp)
                    ) {
                        Text("${account.number} ${account.name}", style = MaterialTheme.typography.bodyMedium)
                        Text(
                            text = "Bokført ${formatAmount(account.bookValue.toDoubleOrNull() ?: 0.0)}" +
                                if (account.id in linkedElsewhere) " · brukt på en annen linje" else "",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Avbryt") } }
    )
}

@Composable
private fun DoneStep(state: MarketValuesUiState, onDone: () -> Unit) {
    val results = state.result?.results.orEmpty()
    val updated = results.count { it.status == "updated" }
    val unchanged = results.count { it.status == "unchanged" }
    val failed = results.filter { it.status == "error" }
    Column(modifier = Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            text = when (updated) {
                0 -> "Ingen kontoer trengte endring."
                1 -> "1 konto er oppdatert."
                else -> "$updated kontoer er oppdatert."
            },
            style = MaterialTheme.typography.titleMedium
        )
        if (unchanged > 0) {
            Text(
                "$unchanged sto allerede på riktig verdi.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        failed.forEach { result ->
            val account = state.account(result.accountId)
            ErrorText("${account?.let { "${it.number} ${it.name}" } ?: "Konto ${result.accountId}"}: ${result.detail ?: "feilet"}")
        }
        Button(onClick = onDone, modifier = Modifier.fillMaxWidth().padding(top = 8.dp)) { Text("Ferdig") }
    }
}

@Composable
private fun ErrorText(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.error,
        modifier = Modifier.padding(vertical = 8.dp, horizontal = 16.dp)
    )
}
