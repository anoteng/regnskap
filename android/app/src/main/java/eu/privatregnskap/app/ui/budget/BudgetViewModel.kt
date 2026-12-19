package eu.privatregnskap.app.ui.budget

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import eu.privatregnskap.app.data.network.dto.BudgetDrilldownEntry
import eu.privatregnskap.app.data.network.dto.BudgetReportResponse
import eu.privatregnskap.app.data.network.dto.BudgetResponse
import eu.privatregnskap.app.data.network.dto.ProjectDrilldownEntry
import eu.privatregnskap.app.data.network.dto.ProjectReportResponse
import eu.privatregnskap.app.data.repository.BudgetRepository
import eu.privatregnskap.app.data.repository.LedgerSelectionRepository
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import javax.inject.Inject

data class BudgetUiState(
    val budgets: List<BudgetResponse> = emptyList(),
    val isLoading: Boolean = false,
    val error: String? = null
)

data class BudgetReportUiState(
    val report: BudgetReportResponse? = null,
    val isLoading: Boolean = false,
    val error: String? = null
)

@HiltViewModel
class BudgetViewModel @Inject constructor(
    private val budgetRepository: BudgetRepository,
    private val ledgerSelection: LedgerSelectionRepository
) : ViewModel() {

    private val _uiState = MutableStateFlow(BudgetUiState())
    val uiState: StateFlow<BudgetUiState> = _uiState.asStateFlow()

    private val _reportState = MutableStateFlow(BudgetReportUiState())
    val reportState: StateFlow<BudgetReportUiState> = _reportState.asStateFlow()

    private val _drilldown = MutableStateFlow<List<BudgetDrilldownEntry>?>(null)
    val drilldown: StateFlow<List<BudgetDrilldownEntry>?> = _drilldown.asStateFlow()

    // Null until loaded; a ledger without projects gets no project report entry
    private val _projectReport = MutableStateFlow<ProjectReportResponse?>(null)
    val projectReport: StateFlow<ProjectReportResponse?> = _projectReport.asStateFlow()

    private val _projectDrilldown = MutableStateFlow<List<ProjectDrilldownEntry>?>(null)
    val projectDrilldown: StateFlow<List<ProjectDrilldownEntry>?> = _projectDrilldown.asStateFlow()

    private var currentLedgerId: Int? = null

    init {
        viewModelScope.launch {
            ledgerSelection.ensureLoaded().onFailure {
                _uiState.value = BudgetUiState(error = "Kunne ikke laste regnskaper")
            }
            ledgerSelection.selectedLedgerId.collect { id ->
                currentLedgerId = id
                clearReport()
                loadBudgets()
                loadProjectReport()
            }
        }
    }

    fun loadBudgets() {
        viewModelScope.launch {
            _uiState.value = BudgetUiState(isLoading = true)
            budgetRepository.getBudgets(currentLedgerId).fold(
                onSuccess = { _uiState.value = BudgetUiState(budgets = it) },
                onFailure = { _uiState.value = BudgetUiState(error = it.message ?: "Ukjent feil") }
            )
        }
    }

    fun loadReport(budgetId: Int) {
        viewModelScope.launch {
            _reportState.value = BudgetReportUiState(isLoading = true)
            budgetRepository.getBudgetReport(currentLedgerId, budgetId).fold(
                onSuccess = { _reportState.value = BudgetReportUiState(report = it) },
                onFailure = { _reportState.value = BudgetReportUiState(error = it.message ?: "Ukjent feil") }
            )
        }
    }

    fun clearReport() {
        _reportState.value = BudgetReportUiState()
        _drilldown.value = null
    }

    fun loadDrilldown(budgetId: Int, accountId: Int, month: Int?) {
        viewModelScope.launch {
            _drilldown.value = null
            budgetRepository.getDrilldown(currentLedgerId, budgetId, accountId, month).onSuccess {
                _drilldown.value = it
            }
        }
    }

    fun clearDrilldown() {
        _drilldown.value = null
    }

    fun loadProjectReport() {
        viewModelScope.launch {
            _projectReport.value = null
            budgetRepository.getProjectReport(currentLedgerId).onSuccess { _projectReport.value = it }
        }
    }

    fun loadProjectDrilldown(projectId: Int, accountId: Int?) {
        viewModelScope.launch {
            _projectDrilldown.value = null
            budgetRepository.getProjectDrilldown(currentLedgerId, projectId, accountId).onSuccess {
                _projectDrilldown.value = it
            }
        }
    }

    fun clearProjectDrilldown() {
        _projectDrilldown.value = null
    }
}
