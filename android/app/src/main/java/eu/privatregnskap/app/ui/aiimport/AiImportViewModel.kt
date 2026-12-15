package eu.privatregnskap.app.ui.aiimport

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import eu.privatregnskap.app.capture.ScreenCaptureHub
import eu.privatregnskap.app.data.network.dto.AiImportCommitResponse
import eu.privatregnskap.app.data.network.dto.AiImportCommitRow
import eu.privatregnskap.app.data.network.dto.AiImportPreviewResponse
import eu.privatregnskap.app.data.network.dto.BankAccountResponse
import eu.privatregnskap.app.data.repository.AiImportRepository
import eu.privatregnskap.app.data.repository.CsvImportRepository
import eu.privatregnskap.app.data.repository.LedgerSelectionRepository
import eu.privatregnskap.app.data.repository.Screenshot
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject

enum class AiImportStep { INPUT, REVIEW, DONE }

const val MAX_SCREENSHOTS = 6

data class AiImportUiState(
    val step: AiImportStep = AiImportStep.INPUT,
    val isLoading: Boolean = false,
    val error: String? = null,

    val bankAccounts: List<BankAccountResponse> = emptyList(),
    val selectedBankAccountId: Int? = null,

    val text: String = "",
    val screenshotNames: List<String> = emptyList(),

    val preview: AiImportPreviewResponse? = null,
    /** Indices into preview.transactions the user keeps. */
    val chosen: Set<Int> = emptySet(),

    val result: AiImportCommitResponse? = null
) {
    val canRead: Boolean
        get() = !isLoading && selectedBankAccountId != null &&
            (text.isNotBlank() || screenshotNames.isNotEmpty())

    val canSave: Boolean get() = !isLoading && chosen.isNotEmpty()
}

@HiltViewModel
class AiImportViewModel @Inject constructor(
    private val repository: AiImportRepository,
    private val csvRepository: CsvImportRepository,
    private val ledgerSelection: LedgerSelectionRepository,
    private val captureHub: ScreenCaptureHub
) : ViewModel() {

    private val _uiState = MutableStateFlow(AiImportUiState())
    val uiState: StateFlow<AiImportUiState> = _uiState.asStateFlow()

    /** Kept out of state: images are large and never need to be rendered from here. */
    private val screenshots = mutableListOf<Screenshot>()
    private var ledgerId: Int? = null

    init {
        // Frames read off the screen while the bank app was in front
        takeCaptures()
        viewModelScope.launch { captureHub.finished.collect { takeCaptures() } }

        viewModelScope.launch {
            ledgerSelection.ensureLoaded()
            ledgerId = ledgerSelection.selected.value
            _uiState.update { it.copy(isLoading = true) }
            csvRepository.getBankAccounts(ledgerId).fold(
                onSuccess = { accounts ->
                    // Credit cards first: they are what banks most often keep out of PSD2
                    val sorted = accounts.sortedByDescending { it.accountType == "CREDIT_CARD" }
                    _uiState.update {
                        it.copy(
                            isLoading = false,
                            bankAccounts = sorted,
                            selectedBankAccountId = sorted.firstOrNull()?.id
                        )
                    }
                },
                onFailure = { e ->
                    _uiState.update {
                        it.copy(isLoading = false, error = e.message ?: "Kunne ikke hente bankkontoer")
                    }
                }
            )
        }
    }

    fun setBankAccount(id: Int) = _uiState.update { it.copy(selectedBankAccountId = id) }

    fun setText(value: String) = _uiState.update { it.copy(text = value) }

    fun addScreenshots(shots: List<Screenshot>) {
        val room = MAX_SCREENSHOTS - screenshots.size
        screenshots.addAll(shots.take(room))
        _uiState.update {
            it.copy(
                screenshotNames = screenshots.map { s -> s.name },
                error = if (shots.size > room) "Maks $MAX_SCREENSHOTS skjermbilder om gangen" else null
            )
        }
    }

    private fun takeCaptures() {
        val shots = captureHub.takeAll()
        if (shots.isNotEmpty()) addScreenshots(shots)
    }

    fun clearScreenshots() {
        screenshots.clear()
        _uiState.update { it.copy(screenshotNames = emptyList()) }
    }

    fun read() {
        val state = _uiState.value
        val accountId = state.selectedBankAccountId ?: return
        if (!state.canRead) return

        viewModelScope.launch {
            _uiState.update { it.copy(isLoading = true, error = null) }
            repository.preview(ledgerId, accountId, state.text, screenshots.toList()).fold(
                onSuccess = { preview ->
                    _uiState.update {
                        it.copy(
                            isLoading = false,
                            step = AiImportStep.REVIEW,
                            preview = preview,
                            // Only what is surely new starts ticked; the rest is the user's call
                            chosen = preview.transactions.indices
                                .filter { i -> preview.transactions[i].status == "new" }
                                .toSet()
                        )
                    }
                },
                onFailure = { e ->
                    _uiState.update {
                        it.copy(isLoading = false, error = e.message ?: "Tolkningen feilet")
                    }
                }
            )
        }
    }

    fun toggle(index: Int) = _uiState.update {
        val row = it.preview?.transactions?.getOrNull(index) ?: return@update it
        if (row.status == "reserved") return@update it
        it.copy(chosen = if (index in it.chosen) it.chosen - index else it.chosen + index)
    }

    fun back() = _uiState.update { it.copy(step = AiImportStep.INPUT, error = null) }

    fun save() {
        val state = _uiState.value
        val preview = state.preview ?: return
        if (!state.canSave) return

        val rows = state.chosen.sorted().map { i ->
            val t = preview.transactions[i]
            AiImportCommitRow(
                date = t.date,
                description = t.description,
                amount = t.amount,
                direction = t.direction,
                // Kept although it looked like one already in the books
                force = t.status == "duplicate"
            )
        }

        viewModelScope.launch {
            _uiState.update { it.copy(isLoading = true, error = null) }
            repository.commit(ledgerId, preview.bankAccountId, rows).fold(
                onSuccess = { result ->
                    _uiState.update {
                        it.copy(isLoading = false, step = AiImportStep.DONE, result = result)
                    }
                },
                onFailure = { e ->
                    _uiState.update {
                        it.copy(isLoading = false, error = e.message ?: "Lagringen feilet")
                    }
                }
            )
        }
    }
}
