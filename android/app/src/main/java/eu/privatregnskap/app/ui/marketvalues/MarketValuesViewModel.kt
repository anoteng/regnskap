package eu.privatregnskap.app.ui.marketvalues

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import eu.privatregnskap.app.data.network.dto.MarketValueAccount
import eu.privatregnskap.app.data.network.dto.MarketValueCommitResponse
import eu.privatregnskap.app.data.network.dto.MarketValueCommitRow
import eu.privatregnskap.app.data.network.dto.MarketValuePreviewResponse
import eu.privatregnskap.app.data.repository.LedgerSelectionRepository
import eu.privatregnskap.app.data.repository.MarketValueRepository
import eu.privatregnskap.app.data.repository.Screenshot
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject

enum class MarketValueStep { INPUT, REVIEW, DONE }

const val MAX_MARKET_SCREENSHOTS = 6

data class MarketValuesUiState(
    val step: MarketValueStep = MarketValueStep.INPUT,
    val isLoading: Boolean = false,
    val error: String? = null,
    val screenshotNames: List<String> = emptyList(),
    val preview: MarketValuePreviewResponse? = null,
    /** Ledger account per row index; starts as the server's suggestion */
    val links: Map<Int, Int?> = emptyMap(),
    /** Row indices the user keeps */
    val chosen: Set<Int> = emptySet(),
    val result: MarketValueCommitResponse? = null
) {
    val canRead: Boolean get() = !isLoading && screenshotNames.isNotEmpty()

    val canSave: Boolean
        get() = !isLoading && chosen.isNotEmpty() && chosen.all { links[it] != null } &&
            chosen.mapNotNull { links[it] }.let { it.size == it.toSet().size }

    fun account(id: Int?): MarketValueAccount? = preview?.accounts?.firstOrNull { it.id == id }
}

@HiltViewModel
class MarketValuesViewModel @Inject constructor(
    private val repository: MarketValueRepository,
    private val ledgerSelection: LedgerSelectionRepository
) : ViewModel() {

    private val _uiState = MutableStateFlow(MarketValuesUiState())
    val uiState: StateFlow<MarketValuesUiState> = _uiState.asStateFlow()

    private val screenshots = mutableListOf<Screenshot>()
    private var ledgerId: Int? = null

    init {
        viewModelScope.launch {
            ledgerSelection.ensureLoaded()
            ledgerId = ledgerSelection.selected.value
        }
    }

    fun addScreenshots(shots: List<Screenshot>) {
        val room = MAX_MARKET_SCREENSHOTS - screenshots.size
        screenshots.addAll(shots.take(room))
        _uiState.update {
            it.copy(
                screenshotNames = screenshots.map { s -> s.name },
                error = if (shots.size > room) "Maks $MAX_MARKET_SCREENSHOTS skjermbilder om gangen" else null
            )
        }
    }

    fun clearScreenshots() {
        screenshots.clear()
        _uiState.update { it.copy(screenshotNames = emptyList()) }
    }

    fun read() {
        if (!_uiState.value.canRead) return
        viewModelScope.launch {
            _uiState.update { it.copy(isLoading = true, error = null) }
            repository.preview(ledgerId, screenshots.toList()).fold(
                onSuccess = { preview ->
                    val links = preview.rows.indices.associateWith { preview.rows[it].accountId }
                    _uiState.update {
                        it.copy(
                            isLoading = false,
                            step = MarketValueStep.REVIEW,
                            preview = preview,
                            links = links,
                            // Only what is linked starts ticked
                            chosen = links.filterValues { id -> id != null }.keys
                        )
                    }
                },
                onFailure = { e ->
                    _uiState.update { it.copy(isLoading = false, error = e.message ?: "Tolkningen feilet") }
                }
            )
        }
    }

    fun toggle(index: Int) = _uiState.update {
        it.copy(chosen = if (index in it.chosen) it.chosen - index else it.chosen + index)
    }

    /** Link a row to an account; the account leaves any other row that had it */
    fun link(index: Int, accountId: Int?) = _uiState.update { state ->
        val links = state.links.mapValues { (i, id) ->
            when {
                i == index -> accountId
                accountId != null && id == accountId -> null
                else -> id
            }
        }
        val wanted = if (accountId != null) state.chosen + index else state.chosen - index
        state.copy(links = links, chosen = wanted.filter { links[it] != null }.toSet())
    }

    fun back() = _uiState.update { it.copy(step = MarketValueStep.INPUT, error = null) }

    fun save() {
        val state = _uiState.value
        val preview = state.preview ?: return
        if (!state.canSave) return
        val rows = state.chosen.sorted().map { i ->
            val row = preview.rows[i]
            MarketValueCommitRow(
                accountId = state.links[i]!!,
                value = row.value,
                provider = row.provider,
                name = row.name
            )
        }
        viewModelScope.launch {
            _uiState.update { it.copy(isLoading = true, error = null) }
            repository.commit(ledgerId, preview.asOf, rows).fold(
                onSuccess = { result ->
                    _uiState.update { it.copy(isLoading = false, step = MarketValueStep.DONE, result = result) }
                },
                onFailure = { e ->
                    _uiState.update { it.copy(isLoading = false, error = e.message ?: "Lagringen feilet") }
                }
            )
        }
    }
}
