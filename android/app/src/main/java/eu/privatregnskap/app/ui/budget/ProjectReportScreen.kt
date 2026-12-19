package eu.privatregnskap.app.ui.budget

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import eu.privatregnskap.app.data.network.dto.ProjectDrilldownEntry
import eu.privatregnskap.app.data.network.dto.ProjectReportLine
import eu.privatregnskap.app.data.network.dto.ProjectReportResponse

/** What a tap on a sum opens: the whole project, or one account within it */
private data class ProjectPick(val project: ProjectReportLine, val accountId: Int?, val title: String)

private fun kroner(value: String?): String {
    val amount = value?.toDoubleOrNull() ?: 0.0
    return "%,.0f".format(amount).replace(',', ' ') + " kr"
}

private fun period(project: ProjectReportLine): String? = when {
    project.startDate != null && project.endDate != null -> "${project.startDate} – ${project.endDate}"
    project.startDate != null -> "fra ${project.startDate}"
    project.endDate != null -> "til ${project.endDate}"
    else -> null
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ProjectReportScreen(
    innerPadding: PaddingValues,
    report: ProjectReportResponse?,
    drilldown: List<ProjectDrilldownEntry>?,
    onBack: () -> Unit,
    onDrilldown: (projectId: Int, accountId: Int?) -> Unit,
    onDrilldownDismiss: () -> Unit
) {
    var expandedId by rememberSaveable { mutableStateOf<Int?>(null) }
    var pick by remember { mutableStateOf<ProjectPick?>(null) }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Prosjektregnskap") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Tilbake")
                    }
                }
            )
        }
    ) { scaffoldPadding ->
        val padding = PaddingValues(
            top = scaffoldPadding.calculateTopPadding(),
            bottom = innerPadding.calculateBottomPadding()
        )
        if (report == null) {
            Box(Modifier.fillMaxWidth().padding(padding).padding(32.dp), contentAlignment = Alignment.Center) {
                CircularProgressIndicator()
            }
            return@Scaffold
        }
        LazyColumn(contentPadding = padding) {
            if (report.byTypeYear.isNotEmpty()) {
                item {
                    Text(
                        "Per type og år",
                        style = MaterialTheme.typography.titleSmall,
                        modifier = Modifier.padding(start = 16.dp, top = 12.dp, bottom = 4.dp)
                    )
                }
                items(report.byTypeYear) { row ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text("${row.projectTypeName} ${row.year}", style = MaterialTheme.typography.bodyMedium)
                            Text(
                                if (row.projectCount == 1) "1 prosjekt" else "${row.projectCount} prosjekter",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Text(kroner(row.totalExpense), style = MaterialTheme.typography.bodyMedium)
                    }
                }
            }
            item {
                Text(
                    "Prosjekter",
                    style = MaterialTheme.typography.titleSmall,
                    modifier = Modifier.padding(start = 16.dp, top = 16.dp, bottom = 4.dp)
                )
            }
            if (report.projects.isEmpty()) {
                item {
                    Text(
                        "Ingen prosjekter",
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(16.dp)
                    )
                }
            }
            items(report.projects, key = { it.id }) { project ->
                ProjectCard(
                    project = project,
                    expanded = expandedId == project.id,
                    onToggle = { expandedId = if (expandedId == project.id) null else project.id },
                    onTotal = {
                        pick = ProjectPick(project, null, project.name)
                        onDrilldown(project.id, null)
                    },
                    onAccount = { accountId, title ->
                        pick = ProjectPick(project, accountId, title)
                        onDrilldown(project.id, accountId)
                    }
                )
            }
        }
    }

    pick?.let { current ->
        ProjectDrilldownSheet(
            title = current.title,
            subtitle = current.project.name.takeIf { current.accountId != null },
            entries = drilldown,
            onDismiss = {
                pick = null
                onDrilldownDismiss()
            }
        )
    }
}

@Composable
private fun ProjectCard(
    project: ProjectReportLine,
    expanded: Boolean,
    onToggle: () -> Unit,
    onTotal: () -> Unit,
    onAccount: (accountId: Int, title: String) -> Unit
) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 4.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        elevation = CardDefaults.cardElevation(defaultElevation = 1.dp)
    ) {
        Column(Modifier.clickable(onClick = onToggle).padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(project.name, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
                    val details = listOfNotNull(
                        project.projectTypeName,
                        period(project),
                        "avsluttet".takeIf { project.isClosed }
                    ).joinToString(" · ")
                    Text(
                        details,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Column(horizontalAlignment = Alignment.End) {
                    Text(
                        kroner(project.totalExpense),
                        style = MaterialTheme.typography.bodyLarge,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.clickable(onClick = onTotal)
                    )
                    if (project.perDay != null && project.days != null) {
                        Text(
                            "${kroner(project.perDay)}/dag · ${project.days} dager",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
            if (expanded) {
                Spacer(Modifier.height(8.dp))
                HorizontalDivider(thickness = 0.5.dp)
                if (project.accounts.isEmpty()) {
                    Text(
                        "Ingen kostnader ført ennå",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 8.dp)
                    )
                }
                project.accounts.forEach { account ->
                    val title = "${account.accountNumber} ${account.accountName}"
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable(enabled = account.accountId != null) {
                                account.accountId?.let { onAccount(it, title) }
                            }
                            .padding(vertical = 6.dp),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(title, style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
                        Text(
                            kroner(account.amount),
                            style = MaterialTheme.typography.bodySmall,
                            textAlign = TextAlign.End,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ProjectDrilldownSheet(
    title: String,
    subtitle: String?,
    entries: List<ProjectDrilldownEntry>?,
    onDismiss: () -> Unit
) {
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
            Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            subtitle?.let {
                Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Spacer(Modifier.height(12.dp))
            when {
                entries == null -> Box(
                    modifier = Modifier.fillMaxWidth().height(120.dp),
                    contentAlignment = Alignment.Center
                ) { CircularProgressIndicator() }
                entries.isEmpty() -> Text(
                    "Ingen transaksjoner",
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    style = MaterialTheme.typography.bodyMedium
                )
                else -> {
                    entries.forEach { entry ->
                        ListItem(
                            headlineContent = { Text(entry.description, style = MaterialTheme.typography.bodyMedium) },
                            supportingContent = {
                                Text(
                                    "${entry.date} · ${entry.accountNumber} ${entry.accountName}",
                                    style = MaterialTheme.typography.bodySmall
                                )
                            },
                            trailingContent = {
                                Text(
                                    kroner(entry.amount.toString()),
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = FontWeight.Medium
                                )
                            }
                        )
                        HorizontalDivider(thickness = 0.5.dp)
                    }
                    Row(Modifier.fillMaxWidth().padding(top = 8.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text("Sum", fontWeight = FontWeight.SemiBold)
                        Text(kroner(entries.sumOf { it.amount }.toString()), fontWeight = FontWeight.SemiBold)
                    }
                }
            }
        }
    }
}
