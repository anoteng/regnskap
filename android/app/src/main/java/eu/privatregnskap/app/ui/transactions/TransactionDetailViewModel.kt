package eu.privatregnskap.app.ui.transactions

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import eu.privatregnskap.app.data.network.dto.AttachmentResponse
import eu.privatregnskap.app.data.network.dto.TransactionResponse
import eu.privatregnskap.app.data.repository.AttachmentRepository
import eu.privatregnskap.app.data.repository.LedgerSelectionRepository
import eu.privatregnskap.app.data.repository.TransactionRepository
import eu.privatregnskap.app.ui.auth.UiState
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import javax.inject.Inject

@HiltViewModel
class TransactionDetailViewModel @Inject constructor(
    savedStateHandle: SavedStateHandle,
    private val transactionRepository: TransactionRepository,
    private val attachmentRepository: AttachmentRepository,
    private val ledgerSelection: LedgerSelectionRepository
) : ViewModel() {

    private val transactionId: Int = savedStateHandle.get<String>("id")?.toIntOrNull() ?: 0

    private val _transaction = MutableStateFlow<UiState<TransactionResponse>>(UiState.Loading)
    val transaction: StateFlow<UiState<TransactionResponse>> = _transaction.asStateFlow()

    // Attachments are extra information, so a failure here leaves the voucher
    // itself readable rather than blanking the screen
    private val _attachments = MutableStateFlow<List<AttachmentResponse>>(emptyList())
    val attachments: StateFlow<List<AttachmentResponse>> = _attachments.asStateFlow()

    // Shown under the switch; the voucher itself stays on screen
    private val _oneOffError = MutableStateFlow<String?>(null)
    val oneOffError: StateFlow<String?> = _oneOffError.asStateFlow()

    init {
        load()
    }

    fun setOneOff(isOneOff: Boolean) {
        val current = (_transaction.value as? UiState.Success)?.data ?: return
        // Flip at once so the switch follows the finger; put it back on failure
        _transaction.value = UiState.Success(current.copy(isOneOff = isOneOff))
        _oneOffError.value = null
        viewModelScope.launch {
            val ledgerId = ledgerSelection.selectedLedgerId.first()
            transactionRepository.setOneOff(id = transactionId, isOneOff = isOneOff, ledgerId = ledgerId)
                .onSuccess { updated ->
                    val shown = (_transaction.value as? UiState.Success)?.data ?: updated
                    _transaction.value = UiState.Success(shown.copy(isOneOff = updated.isOneOff))
                }
                .onFailure { e ->
                    _transaction.value = UiState.Success(current)
                    _oneOffError.value = e.message ?: "Kunne ikke lagre"
                }
        }
    }

    fun load() {
        viewModelScope.launch {
            val ledgerId = ledgerSelection.selectedLedgerId.first()
            _transaction.value = UiState.Loading
            _transaction.value = transactionRepository
                .getTransaction(id = transactionId, ledgerId = ledgerId)
                .fold(
                    onSuccess = { UiState.Success(it) },
                    onFailure = { UiState.Error(it.message ?: "Kunne ikke hente transaksjonen") }
                )
            attachmentRepository
                .getAttachments(ledgerId = ledgerId, transactionId = transactionId)
                .onSuccess { _attachments.value = it }
        }
    }
}
