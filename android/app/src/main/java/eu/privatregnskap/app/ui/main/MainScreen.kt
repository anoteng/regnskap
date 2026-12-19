package eu.privatregnskap.app.ui.main

import android.net.Uri
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.Modifier
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AccountCircle
import androidx.compose.material.icons.filled.AttachFile
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.PieChart
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import eu.privatregnskap.app.ui.aiimport.AiImportScreen
import eu.privatregnskap.app.ui.marketvalues.MarketValuesScreen
import eu.privatregnskap.app.ui.attachments.AttachmentsScreen
import eu.privatregnskap.app.ui.banksync.BankSyncScreen
import eu.privatregnskap.app.ui.budget.BudgetScreen
import eu.privatregnskap.app.ui.dashboard.DashboardScreen
import eu.privatregnskap.app.ui.postingqueue.PostingQueueScreen
import eu.privatregnskap.app.ui.csvimport.CsvImportScreen
import eu.privatregnskap.app.ui.ledger.CreateLedgerScreen
import eu.privatregnskap.app.ui.profile.ProfileScreen
import eu.privatregnskap.app.ui.settlement.SettlementScreen
import eu.privatregnskap.app.ui.settlement.SettlementSetupScreen
import eu.privatregnskap.app.ui.transactions.TransactionDetailScreen
import eu.privatregnskap.app.ui.transactions.TransactionSearchScreen

private sealed class Tab(val route: String, val label: String, val icon: ImageVector) {
    object Dashboard : Tab("tab/dashboard", "Hjem", Icons.Default.Home)
    object PostingQueue : Tab("tab/posting-queue", "Posteringskø", Icons.AutoMirrored.Filled.List)
    object Attachments : Tab("tab/attachments", "Vedlegg", Icons.Default.AttachFile)
    object Budget : Tab("tab/budget", "Budsjett", Icons.Default.PieChart)
    object Profile : Tab("tab/profile", "Profil", Icons.Default.AccountCircle)
}

private val tabs = listOf(Tab.Dashboard, Tab.PostingQueue, Tab.Attachments, Tab.Budget, Tab.Profile)

private const val SETTLEMENT_ROUTE = "settlement"
private const val SETTLEMENT_SETUP_ROUTE = "settlement/setup"
private const val NEW_LEDGER_ROUTE = "ledger/new"
private const val CSV_IMPORT_ROUTE = "transactions/import-csv"
private const val AI_IMPORT_ROUTE = "transactions/import-ai"
private const val MARKET_VALUES_ROUTE = "investments/update"
private const val TRANSACTION_SEARCH_ROUTE = "transactions/search"
private const val TRANSACTION_DETAIL_ROUTE = "transactions/detail"
private const val BANK_SYNC_ROUTE = "bank-sync"

@Composable
fun MainScreen(
    onLogout: () -> Unit,
    initialFileUri: Uri? = null,
    mainViewModel: MainViewModel = hiltViewModel()
) {
    val hasNoLedgers by mainViewModel.hasNoLedgers.collectAsStateWithLifecycle()

    // Nothing to show until the user has a ledger — onboard instead of the tabs
    if (hasNoLedgers) {
        CreateLedgerScreen(
            innerPadding = PaddingValues(),
            onCreated = {}
        )
        return
    }

    val whatsNew by mainViewModel.whatsNew.collectAsStateWithLifecycle()
    whatsNew?.let { text ->
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { mainViewModel.dismissWhatsNew() },
            title = { Text("Nytt i versjon ${eu.privatregnskap.app.BuildConfig.VERSION_NAME}") },
            text = {
                androidx.compose.foundation.layout.Box(
                    Modifier.verticalScroll(androidx.compose.foundation.rememberScrollState())
                ) { Text(text) }
            },
            confirmButton = {
                androidx.compose.material3.TextButton(onClick = { mainViewModel.dismissWhatsNew() }) {
                    Text("OK")
                }
            }
        )
    }

    val navController = rememberNavController()
    val currentEntry by navController.currentBackStackEntryAsState()
    val currentRoute = currentEntry?.destination?.route
    // Bumped when the setup screen saves, so the screens behind it reload
    var settlementRefresh by rememberSaveable { mutableIntStateOf(0) }
    var queueRefresh by rememberSaveable { mutableIntStateOf(0) }

    LaunchedEffect(initialFileUri) {
        if (initialFileUri != null) {
            navController.navigate(Tab.Attachments.route) { launchSingleTop = true }
        }
    }

    Scaffold(
        bottomBar = {
            NavigationBar {
                tabs.forEach { tab ->
                    NavigationBarItem(
                        icon = { Icon(tab.icon, contentDescription = tab.label) },
                        label = { Text(tab.label) },
                        selected = currentRoute == tab.route,
                        onClick = {
                            navController.navigate(tab.route) {
                                popUpTo(navController.graph.findStartDestination().id) {
                                    saveState = true
                                }
                                launchSingleTop = true
                                restoreState = true
                            }
                        }
                    )
                }
            }
        }
    ) { padding ->
        NavHost(
            navController = navController,
            startDestination = Tab.Dashboard.route
        ) {
            composable(Tab.Dashboard.route) {
                DashboardScreen(
                    innerPadding = padding,
                    refreshKey = settlementRefresh,
                    onCreateLedger = { navController.navigate(NEW_LEDGER_ROUTE) { launchSingleTop = true } },
                    onOpenSettlement = { navController.navigate(SETTLEMENT_ROUTE) { launchSingleTop = true } },
                    onUpdateInvestments = { navController.navigate(MARKET_VALUES_ROUTE) { launchSingleTop = true } },
                    onSetUpSettlement = { navController.navigate(SETTLEMENT_SETUP_ROUTE) { launchSingleTop = true } },
                    onSearchTransactions = {
                        navController.navigate(TRANSACTION_SEARCH_ROUTE) { launchSingleTop = true }
                    },
                    onOpenTransaction = { id ->
                        navController.navigate("$TRANSACTION_DETAIL_ROUTE/$id") { launchSingleTop = true }
                    }
                )
            }
            composable(TRANSACTION_SEARCH_ROUTE) {
                TransactionSearchScreen(
                    innerPadding = padding,
                    onBack = { navController.popBackStack() },
                    onOpenTransaction = { id ->
                        navController.navigate("$TRANSACTION_DETAIL_ROUTE/$id") { launchSingleTop = true }
                    }
                )
            }
            composable("$TRANSACTION_DETAIL_ROUTE/{id}") {
                TransactionDetailScreen(
                    innerPadding = padding,
                    onBack = { navController.popBackStack() }
                )
            }
            composable(SETTLEMENT_ROUTE) {
                SettlementScreen(
                    innerPadding = padding,
                    refreshKey = settlementRefresh,
                    onBack = { navController.popBackStack() },
                    onSetUp = { navController.navigate(SETTLEMENT_SETUP_ROUTE) { launchSingleTop = true } }
                )
            }
            composable(SETTLEMENT_SETUP_ROUTE) {
                SettlementSetupScreen(
                    innerPadding = padding,
                    onBack = { navController.popBackStack() },
                    onSaved = {
                        settlementRefresh++
                        navController.popBackStack()
                    }
                )
            }
            composable(Tab.PostingQueue.route) {
                PostingQueueScreen(
                    innerPadding = padding,
                    onImportCsv = { navController.navigate(CSV_IMPORT_ROUTE) { launchSingleTop = true } },
                    onImportAi = { navController.navigate(AI_IMPORT_ROUTE) { launchSingleTop = true } },
                    refreshKey = queueRefresh
                )
            }
            composable(CSV_IMPORT_ROUTE) {
                CsvImportScreen(
                    innerPadding = padding,
                    onBack = { navController.popBackStack() },
                    onImported = {
                        queueRefresh++
                        navController.popBackStack()
                    }
                )
            }
            composable(MARKET_VALUES_ROUTE) {
                MarketValuesScreen(
                    innerPadding = padding,
                    onBack = { navController.popBackStack() },
                    onDone = { navController.popBackStack() }
                )
            }
            composable(AI_IMPORT_ROUTE) {
                AiImportScreen(
                    innerPadding = padding,
                    onBack = { navController.popBackStack() },
                    onImported = {
                        queueRefresh++
                        navController.popBackStack()
                    }
                )
            }
            composable(Tab.Attachments.route) {
                AttachmentsScreen(innerPadding = padding, initialUri = initialFileUri)
            }
            composable(Tab.Budget.route) {
                BudgetScreen(innerPadding = padding)
            }
            composable(Tab.Profile.route) {
                ProfileScreen(
                    onLogout = onLogout,
                    innerPadding = padding,
                    onCreateLedger = { navController.navigate(NEW_LEDGER_ROUTE) { launchSingleTop = true } },
                    onOpenBankSync = { navController.navigate(BANK_SYNC_ROUTE) { launchSingleTop = true } }
                )
            }
            composable(BANK_SYNC_ROUTE) {
                BankSyncScreen(innerPadding = padding, onBack = { navController.popBackStack() })
            }
            composable(NEW_LEDGER_ROUTE) {
                CreateLedgerScreen(
                    innerPadding = padding,
                    onCreated = { navController.popBackStack() },
                    onBack = { navController.popBackStack() }
                )
            }
        }
    }
}
