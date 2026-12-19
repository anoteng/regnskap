package eu.privatregnskap.app.ui.profile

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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import android.Manifest
import android.content.Intent
import android.net.Uri
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.biometric.BiometricPrompt
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AccountBalance
import androidx.compose.material.icons.filled.CardMembership
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Fingerprint
import androidx.compose.material.icons.filled.Key
import androidx.compose.foundation.clickable
import androidx.compose.material.icons.filled.Key
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.SwapHoriz
import androidx.fragment.app.FragmentActivity
import eu.privatregnskap.app.ui.common.LedgerPickerSheet
import eu.privatregnskap.app.ui.common.showBiometricPrompt
import androidx.compose.material3.Switch
import androidx.core.content.ContextCompat
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.credentials.CreatePublicKeyCredentialRequest
import androidx.credentials.CreatePublicKeyCredentialResponse
import androidx.credentials.CredentialManager
import androidx.credentials.exceptions.CreateCredentialException
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import eu.privatregnskap.app.data.network.dto.PasskeyCredentialResponse
import eu.privatregnskap.app.data.network.dto.SubscriptionResponse
import eu.privatregnskap.app.ui.auth.AuthViewModel
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ProfileScreen(
    onLogout: () -> Unit,
    // The bottom navigation bar; without it the last items (Logg ut) sit behind the bar
    innerPadding: androidx.compose.foundation.layout.PaddingValues = androidx.compose.foundation.layout.PaddingValues(),
    onCreateLedger: () -> Unit = {},
    onOpenBankSync: () -> Unit = {},
    authViewModel: AuthViewModel = hiltViewModel(),
    profileViewModel: ProfileViewModel = hiltViewModel()
) {
    val credentials by profileViewModel.credentials.collectAsStateWithLifecycle()
    val isLoading by profileViewModel.isLoading.collectAsStateWithLifecycle()
    val registerOptionsState by profileViewModel.registerOptionsState.collectAsStateWithLifecycle()
    val queueNotificationsEnabled by profileViewModel.queueNotificationsEnabled.collectAsStateWithLifecycle()
    val ledgerName by profileViewModel.ledgerName.collectAsStateWithLifecycle()
    val aiKeyStatus by profileViewModel.aiKeyStatus.collectAsStateWithLifecycle()
    var showAiKeyDialog by remember { mutableStateOf(false) }
    var aiKeyInput by remember { mutableStateOf("") }
    var showLedgerPicker by remember { mutableStateOf(false) }

    val subscription by profileViewModel.subscription.collectAsStateWithLifecycle()
    var showSubscriptionDialog by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        profileViewModel.loadAiKeyStatus()
        profileViewModel.loadSubscription()
    }

    val snackbarHostState = remember { SnackbarHostState() }
    val context = LocalContext.current
    val activity = context as FragmentActivity
    val scope = rememberCoroutineScope()

    val biometricAvailable = remember { authViewModel.isBiometricAvailable() }
    var biometricEnabled by remember { mutableStateOf(authViewModel.isBiometricLoginEnabled()) }

    val notificationPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) profileViewModel.setQueueNotificationsEnabled(true)
    }

    var deleteConfirmId by remember { mutableStateOf<Int?>(null) }
    var renameTarget by remember { mutableStateOf<PasskeyCredentialResponse?>(null) }
    var renameText by remember { mutableStateOf("") }
    var addNameDialog by remember { mutableStateOf(false) }
    var newPasskeyName by remember { mutableStateOf("") }

    LaunchedEffect(Unit) {
        profileViewModel.message.collect { msg ->
            snackbarHostState.showSnackbar(msg)
        }
    }

    // When registration options are ready, trigger CredentialManager
    LaunchedEffect(registerOptionsState) {
        if (registerOptionsState is RegisterOptionsState.Ready) {
            val optionsJson = (registerOptionsState as RegisterOptionsState.Ready).optionsJson
            profileViewModel.resetRegisterOptionsState()
            scope.launch {
                try {
                    val credentialManager = CredentialManager.create(context)
                    val request = CreatePublicKeyCredentialRequest(requestJson = optionsJson)
                    val result = credentialManager.createCredential(context, request)
                    if (result is CreatePublicKeyCredentialResponse) {
                        profileViewModel.completeRegistration(result.registrationResponseJson)
                    }
                } catch (e: CreateCredentialException) {
                    snackbarHostState.showSnackbar(e.message ?: "Passkey-registrering ble avbrutt")
                }
            }
        }
    }

    Scaffold(
        topBar = { TopAppBar(title = { Text("Profil") }) },
        snackbarHost = { SnackbarHost(snackbarHostState) }
    ) { padding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(top = padding.calculateTopPadding())
                .padding(horizontal = 16.dp),
            contentPadding = androidx.compose.foundation.layout.PaddingValues(
                bottom = innerPadding.calculateBottomPadding()
            ),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            item {
                Spacer(modifier = Modifier.height(8.dp))
                Text("Regnskap", style = MaterialTheme.typography.titleMedium)
                Spacer(modifier = Modifier.height(4.dp))
                Card(modifier = Modifier.fillMaxWidth()) {
                    ListItem(
                        headlineContent = { Text("Aktivt regnskap") },
                        supportingContent = { Text(ledgerName ?: "Laster…") },
                        leadingContent = {
                            Icon(Icons.Default.SwapHoriz, contentDescription = null)
                        },
                        modifier = Modifier.clickable { showLedgerPicker = true }
                    )
                }
                Spacer(modifier = Modifier.height(8.dp))
                Text("Abonnement", style = MaterialTheme.typography.titleMedium)
                Spacer(modifier = Modifier.height(4.dp))
                Card(modifier = Modifier.fillMaxWidth()) {
                    ListItem(
                        headlineContent = { Text(subscription?.planName ?: "Laster…") },
                        supportingContent = {
                            Column {
                                subscription?.let { Text(subscriptionSummary(it)) }
                                val storage = subscription?.storage
                                val limit = storage?.limitBytes
                                if (storage != null && limit != null && limit > 0) {
                                    Spacer(modifier = Modifier.height(6.dp))
                                    LinearProgressIndicator(
                                        progress = { (storage.usedBytes.toFloat() / limit).coerceIn(0f, 1f) },
                                        modifier = Modifier.fillMaxWidth(),
                                        color = when {
                                            storage.full -> MaterialTheme.colorScheme.error
                                            storage.warning -> MaterialTheme.colorScheme.tertiary
                                            else -> MaterialTheme.colorScheme.primary
                                        }
                                    )
                                }
                            }
                        },
                        leadingContent = { Icon(Icons.Default.CardMembership, contentDescription = null) },
                        modifier = Modifier.clickable { showSubscriptionDialog = true }
                    )
                }
                Spacer(modifier = Modifier.height(8.dp))
                Text("Bank", style = MaterialTheme.typography.titleMedium)
                Spacer(modifier = Modifier.height(4.dp))
                Card(modifier = Modifier.fillMaxWidth()) {
                    ListItem(
                        headlineContent = { Text("Banksynk fra denne enheten") },
                        supportingContent = { Text("Hent fra SpareBank 1 med din egen nøkkel") },
                        leadingContent = {
                            Icon(Icons.Default.AccountBalance, contentDescription = null)
                        },
                        modifier = Modifier.clickable(onClick = onOpenBankSync)
                    )
                }
                Spacer(modifier = Modifier.height(8.dp))
                Text("AI-gjenkjenning", style = MaterialTheme.typography.titleMedium)
                Spacer(modifier = Modifier.height(4.dp))
                Card(modifier = Modifier.fillMaxWidth()) {
                    ListItem(
                        headlineContent = { Text("Egen API-nøkkel") },
                        supportingContent = {
                            Text(
                                aiKeyStatus?.let {
                                    if (it.configured)
                                        "Lagret (slutter på ${it.hint}). Gjenkjenning kjører på din konto."
                                    else
                                        "Ingen egen nøkkel. Uten nøkkel krever AI Premium."
                                } ?: "Laster…"
                            )
                        },
                        leadingContent = { Icon(Icons.Default.Key, contentDescription = null) },
                        modifier = Modifier.clickable {
                            aiKeyInput = ""
                            showAiKeyDialog = true
                        }
                    )
                }
                Spacer(modifier = Modifier.height(8.dp))
                Text("Innstillinger", style = MaterialTheme.typography.titleMedium)
                Spacer(modifier = Modifier.height(4.dp))
                Card(modifier = Modifier.fillMaxWidth()) {
                    ListItem(
                        headlineContent = { Text("Varsler om posteringskø") },
                        supportingContent = { Text("Varsle om nye transaksjoner i posteringskøen") },
                        leadingContent = {
                            Icon(Icons.Default.Notifications, contentDescription = null)
                        },
                        trailingContent = {
                            Switch(
                                checked = queueNotificationsEnabled,
                                onCheckedChange = { enabled ->
                                    if (enabled) {
                                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                                            val granted = ContextCompat.checkSelfPermission(
                                                context, Manifest.permission.POST_NOTIFICATIONS
                                            ) == PackageManager.PERMISSION_GRANTED
                                            if (granted) {
                                                profileViewModel.setQueueNotificationsEnabled(true)
                                            } else {
                                                notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                                            }
                                        } else {
                                            profileViewModel.setQueueNotificationsEnabled(true)
                                        }
                                    } else {
                                        profileViewModel.setQueueNotificationsEnabled(false)
                                    }
                                }
                            )
                        }
                    )
                }
                if (biometricAvailable) {
                    ListItem(
                        headlineContent = { Text("Innlogging med biometri") },
                        supportingContent = { Text("Bruk fingeravtrykk eller ansiktsgjenkjenning") },
                        leadingContent = {
                            Icon(Icons.Default.Fingerprint, contentDescription = null)
                        },
                        trailingContent = {
                            Switch(
                                checked = biometricEnabled,
                                onCheckedChange = { enable ->
                                    if (enable) {
                                        try {
                                            val cipher = authViewModel.getCipherForEncryption()
                                            showBiometricPrompt(
                                                activity = activity,
                                                title = "Aktiver biometri-innlogging",
                                                cipher = cipher,
                                                onSuccess = { result ->
                                                    result.cryptoObject?.cipher?.let {
                                                        authViewModel.enableBiometricWithCipher(it)
                                                        biometricEnabled = true
                                                    }
                                                }
                                            )
                                        } catch (e: Exception) {
                                            scope.launch {
                                                snackbarHostState.showSnackbar("Kunne ikke aktivere biometri: ${e.message}")
                                            }
                                        }
                                    } else {
                                        authViewModel.disableBiometricLogin()
                                        biometricEnabled = false
                                    }
                                }
                            )
                        }
                    )
                }
                Spacer(modifier = Modifier.height(16.dp))
            }

            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("Passkeys", style = MaterialTheme.typography.titleMedium)
                    IconButton(onClick = { addNameDialog = true }) {
                        Icon(Icons.Default.Add, contentDescription = "Legg til passkey")
                    }
                }
            }

            if (isLoading) {
                item {
                    Box(modifier = Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                        CircularProgressIndicator(modifier = Modifier.size(32.dp))
                    }
                }
            } else if (credentials.isEmpty()) {
                item {
                    Text(
                        "Ingen passkeys registrert",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(vertical = 8.dp)
                    )
                }
            } else {
                items(credentials, key = { it.id }) { cred ->
                    PasskeyItem(
                        credential = cred,
                        onDelete = { deleteConfirmId = cred.id },
                        onRename = {
                            renameTarget = cred
                            renameText = cred.credentialName ?: ""
                        }
                    )
                }
            }

            item {
                Spacer(modifier = Modifier.height(16.dp))
                OutlinedButton(
                    onClick = { addNameDialog = true },
                    modifier = Modifier.fillMaxWidth(),
                    enabled = registerOptionsState !is RegisterOptionsState.Loading
                ) {
                    if (registerOptionsState is RegisterOptionsState.Loading) {
                        CircularProgressIndicator(modifier = Modifier.size(20.dp))
                    } else {
                        Icon(Icons.Default.Key, contentDescription = null)
                        Spacer(modifier = Modifier.size(8.dp))
                        Text("Legg til passkey")
                    }
                }
                Spacer(modifier = Modifier.height(16.dp))
                Button(
                    onClick = {
                        authViewModel.logout()
                        onLogout()
                    },
                    modifier = Modifier.fillMaxWidth(),
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error)
                ) {
                    Text("Logg ut")
                }
                Spacer(modifier = Modifier.height(16.dp))
            }
        }
    }

    if (showAiKeyDialog) {
        AlertDialog(
            onDismissRequest = { showAiKeyDialog = false },
            title = { Text("Egen API-nøkkel") },
            text = {
                Column {
                    Text(
                        "Lim inn en API-nøkkel fra Anthropic (console.anthropic.com). Da kjører AI " +
                            "på din egen konto, og Anthropic fakturerer bruken direkte. Et vanlig " +
                            "Claude-abonnement gir ikke en slik nøkkel. Nøkkelen lagres kryptert " +
                            "og vises aldri igjen.",
                        style = MaterialTheme.typography.bodySmall
                    )
                    Spacer(modifier = Modifier.height(12.dp))
                    OutlinedTextField(
                        value = aiKeyInput,
                        onValueChange = { aiKeyInput = it },
                        label = { Text("sk-ant-…") },
                        singleLine = true,
                        visualTransformation = PasswordVisualTransformation()
                    )
                }
            },
            confirmButton = {
                TextButton(
                    enabled = aiKeyInput.isNotBlank(),
                    onClick = {
                        scope.launch {
                            val error = profileViewModel.saveAiKey(aiKeyInput)
                            showAiKeyDialog = false
                            snackbarHostState.showSnackbar(error ?: "API-nøkkel lagret")
                        }
                    }
                ) { Text("Lagre") }
            },
            dismissButton = {
                Row {
                    if (aiKeyStatus?.configured == true) {
                        TextButton(onClick = {
                            scope.launch {
                                val error = profileViewModel.deleteAiKey()
                                showAiKeyDialog = false
                                snackbarHostState.showSnackbar(error ?: "API-nøkkel fjernet")
                            }
                        }) { Text("Fjern", color = MaterialTheme.colorScheme.error) }
                    }
                    TextButton(onClick = { showAiKeyDialog = false }) { Text("Avbryt") }
                }
            }
        )
    }

    if (showSubscriptionDialog) {
        AlertDialog(
            onDismissRequest = { showSubscriptionDialog = false },
            title = { Text("Abonnement") },
            text = {
                Column {
                    subscription?.plans?.forEach { plan ->
                        Text(
                            "${plan.name}: ${planPrice(plan.priceMonthly, plan.priceYearly)}" +
                                (plan.maxStorageMb?.let { ", ${it / 1024} GB lagring" } ?: ""),
                            style = MaterialTheme.typography.bodyMedium
                        )
                        plan.description?.let {
                            Text(it, style = MaterialTheme.typography.bodySmall)
                        }
                        Spacer(modifier = Modifier.height(8.dp))
                    }
                    Text(
                        "Mer lagring: 10 GB for 20 kr/år.\n\n" +
                            "Betaling med Vipps kommer. Inntil da ordner vi oppgradering manuelt " +
                            "på e-post til $CONTACT_EMAIL. Vil du prøve Basic eller Premium " +
                            "gratis i en måned først, skriv det i e-posten.",
                        style = MaterialTheme.typography.bodySmall
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    showSubscriptionDialog = false
                    val intent = Intent(
                        Intent.ACTION_SENDTO,
                        Uri.parse("mailto:$CONTACT_EMAIL?subject=" + Uri.encode("Abonnement på Privatregnskap.eu"))
                    )
                    runCatching { context.startActivity(intent) }
                        .onFailure { scope.launch { snackbarHostState.showSnackbar("Fant ingen e-postapp. Skriv til $CONTACT_EMAIL") } }
                }) { Text("Send e-post") }
            },
            dismissButton = {
                TextButton(onClick = { showSubscriptionDialog = false }) { Text("Lukk") }
            }
        )
    }

    if (showLedgerPicker) {
        LedgerPickerSheet(
            onDismiss = { showLedgerPicker = false },
            onCreateNew = onCreateLedger
        )
    }

    // Delete confirmation dialog
    if (deleteConfirmId != null) {
        AlertDialog(
            onDismissRequest = { deleteConfirmId = null },
            title = { Text("Slett passkey") },
            text = { Text("Er du sikker på at du vil slette denne passkeyen?") },
            confirmButton = {
                TextButton(onClick = {
                    profileViewModel.deleteCredential(deleteConfirmId!!)
                    deleteConfirmId = null
                }) { Text("Slett", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = {
                TextButton(onClick = { deleteConfirmId = null }) { Text("Avbryt") }
            }
        )
    }

    // Rename dialog
    if (renameTarget != null) {
        AlertDialog(
            onDismissRequest = { renameTarget = null },
            title = { Text("Gi nytt navn") },
            text = {
                OutlinedTextField(
                    value = renameText,
                    onValueChange = { renameText = it },
                    label = { Text("Navn") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        profileViewModel.renameCredential(renameTarget!!.id, renameText.trim())
                        renameTarget = null
                    },
                    enabled = renameText.isNotBlank()
                ) { Text("Lagre") }
            },
            dismissButton = {
                TextButton(onClick = { renameTarget = null }) { Text("Avbryt") }
            }
        )
    }

    // Add passkey name dialog
    if (addNameDialog) {
        AlertDialog(
            onDismissRequest = { addNameDialog = false },
            title = { Text("Legg til passkey") },
            text = {
                Column {
                    Text(
                        "Gi passkeyen et navn (valgfritt):",
                        style = MaterialTheme.typography.bodyMedium
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    OutlinedTextField(
                        value = newPasskeyName,
                        onValueChange = { newPasskeyName = it },
                        label = { Text("Navn (f.eks. Telefon)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    addNameDialog = false
                    profileViewModel.beginRegistration(newPasskeyName.trim().ifBlank { null })
                    newPasskeyName = ""
                }) { Text("Fortsett") }
            },
            dismissButton = {
                TextButton(onClick = {
                    addNameDialog = false
                    newPasskeyName = ""
                }) { Text("Avbryt") }
            }
        )
    }
}

@Composable
private fun PasskeyItem(
    credential: PasskeyCredentialResponse,
    onDelete: () -> Unit,
    onRename: () -> Unit
) {
    Card(modifier = Modifier.fillMaxWidth()) {
        ListItem(
            headlineContent = {
                Text(credential.credentialName ?: "Passkey #${credential.id}")
            },
            supportingContent = {
                Text(
                    "Opprettet: ${credential.createdAt.take(10)}" +
                        (credential.lastUsedAt?.let { " · Sist brukt: ${it.take(10)}" } ?: ""),
                    style = MaterialTheme.typography.bodySmall
                )
            },
            leadingContent = {
                Icon(Icons.Default.Key, contentDescription = null)
            },
            trailingContent = {
                Row {
                    IconButton(onClick = onRename) {
                        Icon(Icons.Default.Edit, contentDescription = "Gi nytt navn")
                    }
                    IconButton(onClick = onDelete) {
                        Icon(
                            Icons.Default.Delete,
                            contentDescription = "Slett",
                            tint = MaterialTheme.colorScheme.error
                        )
                    }
                }
            }
        )
    }
}

/** Until Vipps is in place, upgrades and trial months are handled by email */
private const val CONTACT_EMAIL = "privacy@privatregnskap.eu"

private fun formatBytes(bytes: Long): String {
    val nb = java.util.Locale.forLanguageTag("nb-NO")
    val gb = bytes / (1024.0 * 1024 * 1024)
    if (gb >= 1) return String.format(nb, "%.1f GB", gb)
    val mb = bytes / (1024.0 * 1024)
    return if (mb < 10) String.format(nb, "%.1f MB", mb) else String.format(nb, "%.0f MB", mb)
}

private fun planPrice(monthly: Double, yearly: Double?): String {
    if (monthly <= 0.0) return "0 kr"
    val perYear = yearly?.let { " eller ${it.toInt()} kr/år" } ?: ""
    return "${monthly.toInt()} kr/mnd$perYear"
}

private fun subscriptionSummary(sub: SubscriptionResponse): String {
    val parts = mutableListOf<String>()
    when {
        sub.isFreeForever -> parts += "Gratis for alltid"
        sub.expiresAt != null -> parts += "Gjelder til ${eu.privatregnskap.app.ui.transactions.formatDate(sub.expiresAt)}"
    }
    val storage = sub.storage
    val limit = storage?.limitBytes
    when {
        storage == null -> {}
        storage.full -> parts += "Lagringsplassen er full (${formatBytes(limit ?: 0)}). Trykk for mer plass."
        limit != null -> parts += "Vedlegg: ${formatBytes(storage.usedBytes)} av ${formatBytes(limit)}"
        storage.usedBytes > 0 -> parts += "Vedlegg: ${formatBytes(storage.usedBytes)}"
    }
    if (sub.tier != "PREMIUM") parts += "Trykk for priser og oppgradering"
    return parts.joinToString("\n")
}
