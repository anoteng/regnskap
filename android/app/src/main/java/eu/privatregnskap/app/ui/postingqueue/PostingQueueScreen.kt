package eu.privatregnskap.app.ui.postingqueue

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.UploadFile
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Card
import androidx.compose.material3.AssistChip
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import eu.privatregnskap.app.data.network.dto.AccountResponse
import eu.privatregnskap.app.data.network.dto.ChainSuggestionDto
import eu.privatregnskap.app.data.network.dto.PostingSuggestionDto
import eu.privatregnskap.app.data.network.dto.JournalEntryUpdate
import eu.privatregnskap.app.data.network.dto.TransactionResponse
import eu.privatregnskap.app.data.network.dto.UpdateTransactionRequest
import eu.privatregnskap.app.ui.common.FullScreenImageViewer

// ─── State for journal entry editing ──────────────────────────────────────────

data class EditEntryState(
    val id: Int,          // journal entry id (negative for new entries)
    val accountId: Int? = null,
    val accountNumber: String = "",
    val accountName: String = "",
    val debit: String = "0.00",
    val credit: String = "0.00"
)

private var newEntryCounter = -1
private fun nextEntryId() = newEntryCounter--

// ─── Helper functions ──────────────────────────────────────────────────────────

fun formatAmount(amount: Double): String = String.format(java.util.Locale.US, "%.2f kr", amount)

private fun parseAmount(s: String): Double = s.replace(',', '.').toDoubleOrNull() ?: 0.0
private fun formatEntry(value: Double): String = String.format(java.util.Locale.US, "%.2f", value)

@Composable
private fun SourceBadge(source: String?) {
    val (text, containerColor) = when (source) {
        "CSV_IMPORT" -> "CSV" to MaterialTheme.colorScheme.secondaryContainer
        "BANK_SYNC" -> "Bank" to MaterialTheme.colorScheme.tertiaryContainer
        "AI_IMPORT" -> "AI" to MaterialTheme.colorScheme.primaryContainer
        else -> "Manuell" to MaterialTheme.colorScheme.surfaceVariant
    }
    Surface(
        shape = MaterialTheme.shapes.extraSmall,
        color = containerColor
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelSmall,
            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
        )
    }
}

// ─── Main screen ──────────────────────────────────────────────────────────────

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PostingQueueScreen(
    innerPadding: PaddingValues = PaddingValues(),
    onImportCsv: () -> Unit = {},
    onImportAi: () -> Unit = {},
    refreshKey: Int = 0,
    viewModel: PostingQueueViewModel = hiltViewModel()
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    var importMenuOpen by remember { mutableStateOf(false) }

    // Reload after a CSV import has added transactions to the queue
    LaunchedEffect(refreshKey) {
        if (refreshKey > 0) viewModel.loadAll()
    }
    val accounts by viewModel.accounts.collectAsStateWithLifecycle()
    val chainSuggestions by viewModel.chainSuggestions.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }

    LaunchedEffect(Unit) {
        viewModel.message.collect { msg ->
            snackbarHostState.showSnackbar(msg)
        }
    }

    var expandedId by remember { mutableStateOf<Int?>(null) }
    var editingTransaction by remember { mutableStateOf<TransactionResponse?>(null) }
    var deletingId by remember { mutableStateOf<Int?>(null) }

    val balancedCount = uiState.transactions.count { it.isBalanced() }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        if (uiState.total > 0) "Posteringskø (${uiState.total})"
                        else "Posteringskø"
                    )
                },
                actions = {
                    if (balancedCount > 0) {
                        TextButton(onClick = { viewModel.postAllTransactions() }) {
                            Text("Poster $balancedCount")
                        }
                    }
                    Box {
                        IconButton(onClick = { importMenuOpen = true }) {
                            Icon(Icons.Default.UploadFile, contentDescription = "Importer")
                        }
                        DropdownMenu(
                            expanded = importMenuOpen,
                            onDismissRequest = { importMenuOpen = false }
                        ) {
                            DropdownMenuItem(
                                text = { Text("Fra skjermbilde eller tekst (AI)") },
                                onClick = {
                                    importMenuOpen = false
                                    onImportAi()
                                }
                            )
                            DropdownMenuItem(
                                text = { Text("Fra CSV-fil") },
                                onClick = {
                                    importMenuOpen = false
                                    onImportCsv()
                                }
                            )
                        }
                    }
                    IconButton(onClick = { viewModel.loadAll() }) {
                        Icon(Icons.Default.Refresh, contentDescription = "Last på nytt")
                    }
                }
            )
        },
        snackbarHost = { SnackbarHost(snackbarHostState) }
    ) { scaffoldPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(scaffoldPadding)
                .padding(bottom = innerPadding.calculateBottomPadding())
        ) {
            when {
                uiState.isLoading -> {
                    CircularProgressIndicator(modifier = Modifier.align(Alignment.Center))
                }
                uiState.error != null -> {
                    Text(
                        text = uiState.error!!,
                        color = MaterialTheme.colorScheme.error,
                        modifier = Modifier
                            .align(Alignment.Center)
                            .padding(24.dp)
                    )
                }
                uiState.transactions.isEmpty() -> {
                    Column(
                        modifier = Modifier
                            .align(Alignment.Center)
                            .padding(24.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Icon(
                            imageVector = Icons.Default.CheckCircle,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(48.dp)
                        )
                        Spacer(Modifier.height(8.dp))
                        Text(
                            "Ingen transaksjoner i kø",
                            style = MaterialTheme.typography.bodyLarge
                        )
                    }
                }
                else -> {
                    LazyColumn(modifier = Modifier.fillMaxSize()) {
                        items(uiState.transactions, key = { it.id }) { transaction ->
                            TransactionQueueCard(
                                transaction = transaction,
                                isExpanded = expandedId == transaction.id,
                                onToggleExpand = {
                                    expandedId =
                                        if (expandedId == transaction.id) null else transaction.id
                                },
                                onPost = { viewModel.postTransaction(transaction.id) },
                                onEdit = { editingTransaction = transaction },
                                onDelete = { deletingId = transaction.id }
                            )
                        }
                    }
                }
            }
        }
    }

    // Delete confirmation
    deletingId?.let { id ->
        AlertDialog(
            onDismissRequest = { deletingId = null },
            title = { Text("Slett transaksjon") },
            text = { Text("Er du sikker på at du vil slette denne transaksjonen?") },
            confirmButton = {
                TextButton(onClick = {
                    viewModel.deleteTransaction(id)
                    deletingId = null
                }) {
                    Text("Slett", color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { deletingId = null }) { Text("Avbryt") }
            }
        )
    }

    // Edit bottom sheet
    val transactionAttachments by viewModel.transactionAttachments.collectAsStateWithLifecycle()
    val projects by viewModel.projects.collectAsStateWithLifecycle()
    var fullScreenImageUrl by remember { mutableStateOf<String?>(null) }

    editingTransaction?.let { transaction ->
        LaunchedEffect(transaction.id) {
            viewModel.loadTransactionAttachments(transaction.id)
        }
        val txSuggestions = chainSuggestions.filter {
            it.primaryTransactionId == transaction.id || it.secondaryTransactionId == transaction.id
        }
        EditTransactionSheet(
            transaction = transaction,
            accounts = accounts,
            chainSuggestions = txSuggestions,
            postingSuggestions = uiState.postingSuggestions[transaction.id.toString()] ?: emptyList(),
            otherTransactions = uiState.transactions.filter { it.id != transaction.id },
            attachments = transactionAttachments,
            projects = projects,
            attachmentImageUrl = viewModel::attachmentImageUrl,
            onDismiss = { editingTransaction = null; viewModel.clearTransactionAttachments() },
            onSave = { request, projectId ->
                viewModel.updateTransaction(transaction.id, request, projectId, transaction.projectId)
                editingTransaction = null
            },
            onChain = { primaryId, secondaryId, autoPost ->
                viewModel.chainTransactions(primaryId, secondaryId, autoPost)
                editingTransaction = null
            },
            onImageTap = { url -> fullScreenImageUrl = url }
        )
    }

    fullScreenImageUrl?.let { url ->
        FullScreenImageViewer(
            imageUrl = url,
            onDismiss = { fullScreenImageUrl = null }
        )
    }
}

// ─── Transaction card ──────────────────────────────────────────────────────────

@Composable
private fun TransactionQueueCard(
    transaction: TransactionResponse,
    isExpanded: Boolean,
    onToggleExpand: () -> Unit,
    onPost: () -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit
) {
    val balanced = transaction.isBalanced()
    val totalDebit = transaction.journalEntries.sumOf { it.debit ?: 0.0 }
    val totalCredit = transaction.journalEntries.sumOf { it.credit ?: 0.0 }
    val amount = transaction.totalAmount()

    Card(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 4.dp),
        elevation = CardDefaults.cardElevation(defaultElevation = 1.dp)
    ) {
        Column {
            // Header — always visible
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(onClick = onToggleExpand)
                    .padding(12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    imageVector = if (balanced) Icons.Default.CheckCircle else Icons.Default.Warning,
                    contentDescription = null,
                    tint = if (balanced) MaterialTheme.colorScheme.primary
                    else MaterialTheme.colorScheme.error,
                    modifier = Modifier.size(20.dp)
                )
                Spacer(Modifier.width(8.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = transaction.description,
                        style = MaterialTheme.typography.bodyMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Text(
                            text = transaction.transactionDate,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        SourceBadge(transaction.source)
                    }
                }
                Spacer(Modifier.width(8.dp))
                Text(
                    text = formatAmount(amount),
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Medium
                )
                Spacer(Modifier.width(4.dp))
                Icon(
                    imageVector = if (isExpanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(20.dp)
                )
            }

            // Expanded content
            AnimatedVisibility(visible = isExpanded) {
                Column {
                    HorizontalDivider()

                    // Journal entries
                    transaction.journalEntries.forEach { entry ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 3.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = entry.displayName(),
                                style = MaterialTheme.typography.bodySmall,
                                modifier = Modifier.weight(1f),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            if ((entry.debit ?: 0.0) > 0.001) {
                                Text(
                                    text = "D: ${formatAmount(entry.debit ?: 0.0)}",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.primary
                                )
                            }
                            if ((entry.credit ?: 0.0) > 0.001) {
                                Spacer(Modifier.width(8.dp))
                                Text(
                                    text = "K: ${formatAmount(entry.credit ?: 0.0)}",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.error
                                )
                            }
                        }
                    }

                    if (!balanced) {
                        val diff = kotlin.math.abs(totalDebit - totalCredit)
                        Text(
                            text = if (transaction.journalEntries.size < 2)
                                "Legg til motposter i Rediger"
                            else "Ikke balansert — diff: ${formatAmount(diff)}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp)
                        )
                    }

                    HorizontalDivider()

                    // Action buttons
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 8.dp, vertical = 8.dp),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        if (balanced) {
                            Button(
                                onClick = onPost,
                                modifier = Modifier.weight(1f)
                            ) { Text("Poster") }
                        }
                        OutlinedButton(
                            onClick = onEdit,
                            modifier = Modifier.weight(1f)
                        ) { Text("Rediger") }
                        OutlinedButton(
                            onClick = onDelete,
                            modifier = Modifier.weight(if (balanced) 1f else 0.8f),
                            colors = ButtonDefaults.outlinedButtonColors(
                                contentColor = MaterialTheme.colorScheme.error
                            ),
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.error)
                        ) { Text("Slett") }
                    }
                }
            }
        }
    }
}

// ─── Edit bottom sheet ─────────────────────────────────────────────────────────

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun EditTransactionSheet(
    transaction: TransactionResponse,
    accounts: List<AccountResponse>,
    chainSuggestions: List<ChainSuggestionDto>,
    postingSuggestions: List<PostingSuggestionDto>,
    otherTransactions: List<TransactionResponse>,
    attachments: List<eu.privatregnskap.app.data.network.dto.AttachmentResponse>,
    projects: List<eu.privatregnskap.app.data.network.dto.ProjectResponse>,
    attachmentImageUrl: (Int) -> String,
    onDismiss: () -> Unit,
    onSave: (UpdateTransactionRequest, Int?) -> Unit,
    onChain: (primaryId: Int, secondaryId: Int, autoPost: Boolean) -> Unit,
    onImageTap: (String) -> Unit
) {
    var date by remember { mutableStateOf(transaction.transactionDate) }
    var description by remember { mutableStateOf(transaction.description) }
    var reference by remember { mutableStateOf(transaction.reference ?: "") }
    var projectId by remember { mutableStateOf(transaction.projectId) }

    val entries = remember {
        mutableStateListOf(*transaction.journalEntries.map { entry ->
            EditEntryState(
                id = entry.id,
                accountId = entry.accountId,
                accountNumber = entry.account?.accountNumber ?: "",
                accountName = entry.account?.accountName ?: "",
                debit = if ((entry.debit ?: 0.0) > 0.001) formatEntry(entry.debit!!) else "0.00",
                credit = if ((entry.credit ?: 0.0) > 0.001) formatEntry(entry.credit!!) else "0.00"
            )
        }.toTypedArray())
    }

    var showChainPicker by remember { mutableStateOf(false) }

    val totalDebit = entries.sumOf { parseAmount(it.debit) }
    val totalCredit = entries.sumOf { parseAmount(it.credit) }
    val diff = kotlin.math.abs(totalDebit - totalCredit)
    val balanced = diff < 0.01 && entries.size >= 2
    val allAccountsValid = entries.all { it.accountId != null }
    val canSave = balanced && allAccountsValid

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp)
                .padding(bottom = 32.dp)
        ) {
            Text("Rediger transaksjon", style = MaterialTheme.typography.titleLarge)
            Spacer(Modifier.height(16.dp))

            OutlinedTextField(
                value = date,
                onValueChange = { date = it },
                label = { Text("Dato") },
                placeholder = { Text("ÅÅÅÅ-MM-DD") },
                modifier = Modifier.fillMaxWidth(),
                singleLine = true
            )
            Spacer(Modifier.height(8.dp))

            OutlinedTextField(
                value = description,
                onValueChange = { description = it },
                label = { Text("Beskrivelse") },
                modifier = Modifier.fillMaxWidth(),
                singleLine = true
            )
            Spacer(Modifier.height(8.dp))

            OutlinedTextField(
                value = reference,
                onValueChange = { reference = it },
                label = { Text("Referanse (valgfritt)") },
                modifier = Modifier.fillMaxWidth(),
                singleLine = true
            )
            if (projects.isNotEmpty()) {
                Spacer(Modifier.height(8.dp))
                eu.privatregnskap.app.ui.transactions.ProjectDropdown(
                    projects = projects,
                    selectedId = projectId,
                    label = "Prosjekt (valgfritt)",
                    onSelect = { projectId = it }
                )
            }
            Spacer(Modifier.height(16.dp))

            Text("Posteringer", style = MaterialTheme.typography.titleMedium)
            Spacer(Modifier.height(8.dp))

            if (postingSuggestions.isNotEmpty()) {
                Text(
                    "Tidligere postert til samme leverandør:",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Row(
                    modifier = Modifier
                        .horizontalScroll(rememberScrollState())
                        .padding(vertical = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    postingSuggestions.forEach { suggestion ->
                        AssistChip(
                            onClick = {
                                // A bank-synced draft holds only the bank line, which
                                // already has an account — add a line rather than
                                // overwriting the one that came from the bank
                                val empty = entries.indexOfFirst { it.accountId == null }
                                if (empty >= 0) {
                                    entries[empty] = entries[empty].copy(
                                        accountId = suggestion.accountId,
                                        accountNumber = suggestion.accountNumber,
                                        accountName = suggestion.accountName
                                    )
                                } else {
                                    val debitSum = entries.sumOf { it.debit.toDoubleOrNull() ?: 0.0 }
                                    val creditSum = entries.sumOf { it.credit.toDoubleOrNull() ?: 0.0 }
                                    val diff = creditSum - debitSum
                                    entries.add(
                                        EditEntryState(
                                            id = nextEntryId(),
                                            accountId = suggestion.accountId,
                                            accountNumber = suggestion.accountNumber,
                                            accountName = suggestion.accountName,
                                            debit = if (diff > 0.01) formatEntry(diff) else "0.00",
                                            credit = if (diff < -0.01) formatEntry(-diff) else "0.00"
                                        )
                                    )
                                }
                            },
                            label = {
                                Text("${suggestion.accountNumber} ${suggestion.accountName} · ${suggestion.timesUsed}\u00d7")
                            }
                        )
                    }
                }
                Spacer(Modifier.height(8.dp))
            }

            entries.forEachIndexed { idx, entry ->
                key(entry.id) {
                    JournalEntryEditor(
                        entry = entry,
                        accounts = accounts,
                        canRemove = entries.size > 1,
                        onUpdate = { updated -> entries[idx] = updated },
                        onRemove = { entries.removeAt(idx) }
                    )
                    Spacer(Modifier.height(8.dp))
                }
            }

            // Inline balance status — visible without scrolling past keyboard
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(
                    containerColor = if (balanced)
                        MaterialTheme.colorScheme.secondaryContainer
                    else
                        MaterialTheme.colorScheme.errorContainer
                )
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column {
                        Text(
                            "D: ${formatAmount(totalDebit)}  K: ${formatAmount(totalCredit)}",
                            style = MaterialTheme.typography.bodySmall
                        )
                    }
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Icon(
                            imageVector = if (balanced) Icons.Default.CheckCircle else Icons.Default.Warning,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp),
                            tint = if (balanced)
                                MaterialTheme.colorScheme.onSecondaryContainer
                            else
                                MaterialTheme.colorScheme.onErrorContainer
                        )
                        Text(
                            text = if (balanced) "Balansert"
                            else "Diff: ${formatAmount(diff)}",
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.Bold,
                            color = if (balanced)
                                MaterialTheme.colorScheme.onSecondaryContainer
                            else
                                MaterialTheme.colorScheme.onErrorContainer
                        )
                    }
                }
            }

            Spacer(Modifier.height(8.dp))

            // Pre-fill balance difference for new entry
            val prefilledDebit = if (totalCredit > totalDebit + 0.01) formatEntry(totalCredit - totalDebit) else "0.00"
            val prefilledCredit = if (totalDebit > totalCredit + 0.01) formatEntry(totalDebit - totalCredit) else "0.00"

            OutlinedButton(
                onClick = {
                    entries.add(
                        EditEntryState(
                            id = nextEntryId(),
                            debit = prefilledDebit,
                            credit = prefilledCredit
                        )
                    )
                },
                modifier = Modifier.fillMaxWidth()
            ) {
                Icon(Icons.Default.Add, contentDescription = null)
                Spacer(Modifier.width(8.dp))
                Text("Legg til postering")
            }

            // Only the receipts already matched; matching itself happens from the receipt side
            if (attachments.isNotEmpty()) {
                Spacer(Modifier.height(16.dp))
                Text("Vedlegg", style = MaterialTheme.typography.titleMedium)
                Spacer(Modifier.height(8.dp))
                attachments.forEach { att ->
                    val isPdf = att.mimeType == "application/pdf"
                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
                    ) {
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .padding(8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            if (isPdf) {
                                Icon(
                                    Icons.Default.Description,
                                    contentDescription = "PDF",
                                    modifier = Modifier.size(48.dp),
                                    tint = MaterialTheme.colorScheme.error
                                )
                            } else {
                                coil.compose.AsyncImage(
                                    model = attachmentImageUrl(att.id),
                                    contentDescription = null,
                                    modifier = Modifier
                                        .size(56.dp)
                                        .clickable { onImageTap(attachmentImageUrl(att.id)) },
                                    contentScale = androidx.compose.ui.layout.ContentScale.Crop
                                )
                            }
                            Column(Modifier.weight(1f)) {
                                Text(
                                    att.originalFilename ?: if (att.attachmentType == "INVOICE") "Faktura" else "Kvittering",
                                    style = MaterialTheme.typography.bodySmall,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                val vendor = att.aiExtractedVendor
                                if (vendor != null) Text(vendor, style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.primary)
                                val amount = att.amount ?: att.aiExtractedAmount
                                if (amount != null) Text("%.2f kr".format(amount), style = MaterialTheme.typography.bodySmall)
                            }
                        }
                    }
                    Spacer(Modifier.height(6.dp))
                }
            }

            Spacer(Modifier.height(16.dp))

            // Chain section
            Text("Kjeding", style = MaterialTheme.typography.titleMedium)
            Spacer(Modifier.height(8.dp))

            // Auto-detected suggestions for this transaction
            if (chainSuggestions.isNotEmpty()) {
                chainSuggestions.forEach { suggestion ->
                    val isThisPrimary = suggestion.primaryTransactionId == transaction.id
                    val otherDesc = if (isThisPrimary) suggestion.secondaryDescription else suggestion.primaryDescription
                    val otherAccount = if (isThisPrimary) suggestion.secondaryAccountName else suggestion.primaryAccountName
                    // Always keep API-suggested primary/secondary order regardless of which tx is open
                    val correctPrimaryId = suggestion.primaryTransactionId
                    val correctSecondaryId = suggestion.secondaryTransactionId
                    val confidence = if (suggestion.confidence == "HIGH") "Sikker match" else "Sannsynlig match"

                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        colors = CardDefaults.cardColors(
                            containerColor = MaterialTheme.colorScheme.primaryContainer
                        )
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(12.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    confidence,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.primary
                                )
                                Text(
                                    otherDesc,
                                    style = MaterialTheme.typography.bodySmall,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    "$otherAccount · ${formatAmount(suggestion.amount)}",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            Column(horizontalAlignment = Alignment.End) {
                                TextButton(onClick = { onChain(correctPrimaryId, correctSecondaryId, false) }) {
                                    Text("Kjed")
                                }
                                TextButton(onClick = { onChain(correctPrimaryId, correctSecondaryId, true) }) {
                                    Text("Kjed+poster")
                                }
                            }
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                }
            }

            OutlinedButton(
                onClick = { showChainPicker = true },
                modifier = Modifier.fillMaxWidth()
            ) {
                Icon(Icons.Default.Link, contentDescription = null)
                Spacer(Modifier.width(8.dp))
                Text("Kjed manuelt")
            }

            Spacer(Modifier.height(16.dp))

            // Save / Cancel
            if (!canSave) {
                Text(
                    text = if (!balanced) "Bilag er ikke balansert (diff: ${formatAmount(diff)})"
                    else "Velg konto for alle posteringer",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.padding(bottom = 4.dp)
                )
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedButton(
                    onClick = onDismiss,
                    modifier = Modifier.weight(1f)
                ) { Text("Avbryt") }
                Button(
                    onClick = {
                        if (canSave) {
                            onSave(
                                UpdateTransactionRequest(
                                    transactionDate = date,
                                    description = description,
                                    reference = reference.ifBlank { null },
                                    journalEntries = entries.mapNotNull { e ->
                                        e.accountId?.let { accountId ->
                                            JournalEntryUpdate(
                                                accountId = accountId,
                                                debit = parseAmount(e.debit),
                                                credit = parseAmount(e.credit)
                                            )
                                        }
                                    }
                                ),
                                projectId
                            )
                        }
                    },
                    enabled = canSave,
                    modifier = Modifier.weight(1f)
                ) { Text("Lagre") }
            }
        }
    }

    if (showChainPicker) {
        ChainPickerSheet(
            transactions = otherTransactions,
            onChain = { otherId, autoPost ->
                // Manual pick: current transaction is primary, selected is secondary
                onChain(transaction.id, otherId, autoPost)
                showChainPicker = false
            },
            onDismiss = { showChainPicker = false }
        )
    }
}

// ─── Journal entry editor ──────────────────────────────────────────────────────

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun JournalEntryEditor(
    entry: EditEntryState,
    accounts: List<AccountResponse>,
    canRemove: Boolean,
    onUpdate: (EditEntryState) -> Unit,
    onRemove: () -> Unit
) {
    var showAccountPicker by remember { mutableStateOf(false) }

    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceVariant
        )
    ) {
        Column(modifier = Modifier.padding(8.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(modifier = Modifier.weight(1f)) {
                    // OutlinedTextField fanger opp trykk selv når readOnly = true
                    // (for fokus/markør) før en ytre clickable-modifier rekker å
                    // reagere. Derfor: enabled = false (med farger som ser
                    // "aktive" ut) + en gjennomsiktig klikkbar overlegg-boks.
                    OutlinedTextField(
                        value = if (entry.accountId != null) "${entry.accountNumber} ${entry.accountName}" else "",
                        onValueChange = {},
                        label = { Text("Konto") },
                        placeholder = { Text("Velg konto...") },
                        modifier = Modifier.fillMaxWidth(),
                        enabled = false,
                        singleLine = true,
                        trailingIcon = {
                            Icon(Icons.Default.Search, contentDescription = null)
                        },
                        colors = OutlinedTextFieldDefaults.colors(
                            disabledTextColor = MaterialTheme.colorScheme.onSurface,
                            disabledBorderColor = MaterialTheme.colorScheme.outline,
                            disabledLabelColor = MaterialTheme.colorScheme.onSurfaceVariant,
                            disabledPlaceholderColor = MaterialTheme.colorScheme.onSurfaceVariant,
                            disabledTrailingIconColor = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    )
                    Box(
                        modifier = Modifier
                            .matchParentSize()
                            .clickable { showAccountPicker = true }
                    )
                }
                if (canRemove) {
                    Spacer(Modifier.width(4.dp))
                    IconButton(
                        onClick = onRemove,
                        modifier = Modifier.size(36.dp)
                    ) {
                        Icon(
                            Icons.Default.Close,
                            contentDescription = "Fjern",
                            tint = MaterialTheme.colorScheme.error,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }
            }

            Spacer(Modifier.height(4.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedTextField(
                    value = entry.debit,
                    onValueChange = { onUpdate(entry.copy(debit = it)) },
                    label = { Text("Debet") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    modifier = Modifier.weight(1f),
                    singleLine = true
                )
                OutlinedTextField(
                    value = entry.credit,
                    onValueChange = { onUpdate(entry.copy(credit = it)) },
                    label = { Text("Kredit") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    modifier = Modifier.weight(1f),
                    singleLine = true
                )
            }
        }
    }

    if (showAccountPicker) {
        AccountPickerSheet(
            accounts = accounts,
            onSelect = { account ->
                onUpdate(
                    entry.copy(
                        accountId = account.id,
                        accountNumber = account.accountNumber,
                        accountName = account.accountName
                    )
                )
                showAccountPicker = false
            },
            onDismiss = { showAccountPicker = false }
        )
    }
}

// ─── Account picker dialog ─────────────────────────────────────────────────────
// Bruker Dialog (ikke ModalBottomSheet) fordi denne åpnes oppå et annet bunnark
// (Rediger transaksjon). To nøstede ModalBottomSheet kolliderer om fokus/touch-
// håndtering og gjør at den underliggende sheeten slutter å reagere på input.

@Composable
private fun AccountPickerSheet(
    accounts: List<AccountResponse>,
    onSelect: (AccountResponse) -> Unit,
    onDismiss: () -> Unit
) {
    var search by remember { mutableStateOf("") }

    val filtered = remember(search, accounts) {
        if (search.isEmpty()) accounts
        else accounts.filter {
            it.accountNumber.startsWith(search) ||
                    it.accountName.contains(search, ignoreCase = true)
        }
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            modifier = Modifier
                .fillMaxSize()
                .padding(top = 48.dp),
            shape = MaterialTheme.shapes.large
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(16.dp)
            ) {
                Text("Velg konto", style = MaterialTheme.typography.titleLarge)
                Spacer(Modifier.height(12.dp))

                OutlinedTextField(
                    value = search,
                    onValueChange = { search = it },
                    label = { Text("Søk kontonummer eller navn") },
                    leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true
                )
                Spacer(Modifier.height(8.dp))

                LazyColumn(modifier = Modifier.weight(1f)) {
                    if (filtered.isEmpty()) {
                        item {
                            Text(
                                "Ingen kontoer funnet",
                                modifier = Modifier.padding(16.dp),
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                    items(filtered, key = { it.id }) { account ->
                        ListItem(
                            headlineContent = { Text(account.accountName) },
                            supportingContent = { Text(account.accountNumber) },
                            modifier = Modifier.clickable { onSelect(account) }
                        )
                        HorizontalDivider()
                    }
                }

                Spacer(Modifier.height(8.dp))
                TextButton(
                    onClick = onDismiss,
                    modifier = Modifier.align(Alignment.End)
                ) {
                    Text("Avbryt")
                }
            }
        }
    }
}

// ─── Manual chain picker ───────────────────────────────────────────────────────

// Bruker Dialog (ikke ModalBottomSheet) — denne åpnes oppå "Rediger transaksjon"-
// bunnarket, og to nøstede ModalBottomSheet kolliderer om fokus/touch (se forklaring
// ved AccountPickerSheet over).
@Composable
private fun ChainPickerSheet(
    transactions: List<TransactionResponse>,
    onChain: (Int, Boolean) -> Unit,
    onDismiss: () -> Unit
) {
    var search by remember { mutableStateOf("") }
    var selectedId by remember { mutableStateOf<Int?>(null) }

    val filtered = remember(search, transactions) {
        if (search.isEmpty()) transactions
        else transactions.filter {
            it.description.contains(search, ignoreCase = true) ||
                    it.transactionDate.contains(search)
        }
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            modifier = Modifier
                .fillMaxSize()
                .padding(top = 48.dp),
            shape = MaterialTheme.shapes.large
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(16.dp)
            ) {
                Text("Kjed med transaksjon", style = MaterialTheme.typography.titleLarge)
                Spacer(Modifier.height(12.dp))

                OutlinedTextField(
                    value = search,
                    onValueChange = { search = it },
                    label = { Text("Søk") },
                    leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true
                )
                Spacer(Modifier.height(8.dp))

                LazyColumn(modifier = Modifier.weight(1f)) {
                if (filtered.isEmpty()) {
                    item {
                        Text(
                            "Ingen transaksjoner",
                            modifier = Modifier.padding(16.dp),
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
                    items(filtered, key = { it.id }) { t ->
                        val amount = t.totalAmount()
                        val isSelected = selectedId == t.id
                        ListItem(
                            headlineContent = {
                                Text(
                                    t.description,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            },
                            supportingContent = {
                                Text("${t.transactionDate} · ${formatAmount(amount)}")
                            },
                            leadingContent = if (isSelected) {
                                {
                                    Icon(
                                        Icons.Default.CheckCircle,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.primary
                                    )
                                }
                            } else null,
                            modifier = Modifier.clickable {
                                selectedId = if (selectedId == t.id) null else t.id
                            },
                            colors = if (isSelected)
                                ListItemDefaults.colors(
                                    containerColor = MaterialTheme.colorScheme.primaryContainer
                                )
                            else ListItemDefaults.colors()
                        )
                        HorizontalDivider()
                    }
                }

                selectedId?.let { id ->
                    Spacer(Modifier.height(12.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OutlinedButton(
                            onClick = { onChain(id, false) },
                            modifier = Modifier.weight(1f)
                        ) { Text("Kjed") }
                        Button(
                            onClick = { onChain(id, true) },
                            modifier = Modifier.weight(1f)
                        ) { Text("Kjed + poster") }
                    }
                }

                Spacer(Modifier.height(8.dp))
                OutlinedButton(
                    onClick = onDismiss,
                    modifier = Modifier.fillMaxWidth()
                ) { Text("Avbryt") }
            }
        }
    }
}
