package eu.privatregnskap.app.ui.main

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import eu.privatregnskap.app.data.repository.LedgerSelectionRepository
import eu.privatregnskap.app.WhatsNewManager
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import javax.inject.Inject

@HiltViewModel
class MainViewModel @Inject constructor(
    private val ledgerSelection: LedgerSelectionRepository,
    private val whatsNewManager: WhatsNewManager
) : ViewModel() {

    // Shown once after an update, never before login since this lives behind it
    private val _whatsNew = MutableStateFlow(whatsNewManager.pendingText())
    val whatsNew: StateFlow<String?> = _whatsNew.asStateFlow()

    fun dismissWhatsNew() {
        whatsNewManager.markSeen()
        _whatsNew.value = null
    }

    /** When true the user has no ledgers at all and must create one first. */
    val hasNoLedgers: StateFlow<Boolean> = ledgerSelection.hasNoLedgers

    init {
        viewModelScope.launch { ledgerSelection.ensureLoaded() }
    }
}
