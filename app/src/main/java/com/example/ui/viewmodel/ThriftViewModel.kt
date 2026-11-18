package com.example.ui.viewmodel

import android.graphics.Bitmap
import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.ThriftAiRepository
import com.example.data.ThriftVaultRepository
import com.example.model.AnalyzedItemResult
import com.example.model.FindStatus
import com.example.model.ItemCondition
import com.example.model.ResellChannel
import com.example.model.ResellPitchResult
import com.example.model.ResellPriceEngine
import com.example.model.ResellRecommendation
import com.example.model.ThriftFind
import com.google.firebase.firestore.FirebaseFirestoreException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

sealed interface ScanUiState {
    data object Idle : ScanUiState
    data object Analyzing : ScanUiState
    data class Success(
        val items: List<AnalyzedItemResult>,
        val selectedIndex: Int = 0
    ) : ScanUiState
    data class Error(val message: String) : ScanUiState
}

sealed interface VaultUiState {
    data object Loading : VaultUiState
    data class Success(val finds: List<ThriftFind>) : VaultUiState
    data class Error(val message: String) : VaultUiState
}

sealed interface ResellPitchUiState {
    data object Idle : ResellPitchUiState
    data object Loading : ResellPitchUiState
    data class Success(val pitch: ResellPitchResult) : ResellPitchUiState
    data class Error(val message: String) : ResellPitchUiState
}

data class ResellToolState(
    val linkedFindId: String? = null,
    val linkedFindStatus: FindStatus? = null,
    val itemName: String = "",
    val makerOrBrand: String = "",
    val specs: String = "",
    val baseFairMarketValueInput: String = "45",
    val purchaseCostInput: String = "",
    val condition: ItemCondition = ItemCondition.GOOD,
    val channel: ResellChannel = ResellChannel.EBAY,
    val isLookingUpValue: Boolean = false,
    val lookupError: String? = null,
    val pitchState: ResellPitchUiState = ResellPitchUiState.Idle
) {
    val parsedBaseValue: Double
        get() = baseFairMarketValueInput.toDoubleOrNull()?.coerceIn(0.0, 1_000_000.0) ?: 0.0

    val parsedPurchaseCost: Double
        get() = purchaseCostInput.toDoubleOrNull()?.coerceIn(0.0, 1_000_000.0) ?: 0.0

    val activeRecommendation: ResellRecommendation
        get() = ResellPriceEngine.calculate(
            baseFairMarketValue = parsedBaseValue,
            condition = condition,
            channel = channel,
            purchaseCost = parsedPurchaseCost
        )

    val allChannelComparisons: List<ResellRecommendation>
        get() = ResellChannel.entries.map { ch ->
            ResellPriceEngine.calculate(
                baseFairMarketValue = parsedBaseValue,
                condition = condition,
                channel = ch,
                purchaseCost = parsedPurchaseCost
            )
        }
}

class ThriftViewModel(
    private val aiRepository: ThriftAiRepository,
    private val vaultRepository: ThriftVaultRepository,
    private val currentUserId: String
) : ViewModel() {

    private val _selectedBitmap = MutableStateFlow<Bitmap?>(null)
    val selectedBitmap: StateFlow<Bitmap?> = _selectedBitmap.asStateFlow()

    private val _userClues = MutableStateFlow("")
    val userClues: StateFlow<String> = _userClues.asStateFlow()

    private val _detectMultipleItems = MutableStateFlow(true)
    val detectMultipleItems: StateFlow<Boolean> = _detectMultipleItems.asStateFlow()

    private val _scanState = MutableStateFlow<ScanUiState>(ScanUiState.Idle)
    val scanState: StateFlow<ScanUiState> = _scanState.asStateFlow()

    private val _savedItemIndices = MutableStateFlow<Set<Int>>(emptySet())
    val savedItemIndices: StateFlow<Set<Int>> = _savedItemIndices.asStateFlow()

    private val _isSavingFind = MutableStateFlow(false)
    val isSavingFind: StateFlow<Boolean> = _isSavingFind.asStateFlow()

    private val _vaultSearchQuery = MutableStateFlow("")
    val vaultSearchQuery: StateFlow<String> = _vaultSearchQuery.asStateFlow()

    private val _vaultStatusFilter = MutableStateFlow<FindStatus?>(null)
    val vaultStatusFilter: StateFlow<FindStatus?> = _vaultStatusFilter.asStateFlow()

    private val _resellState = MutableStateFlow(ResellToolState())
    val resellState: StateFlow<ResellToolState> = _resellState.asStateFlow()

    private val _actionMessage = MutableStateFlow<String?>(null)
    val actionMessage: StateFlow<String?> = _actionMessage.asStateFlow()

    val vaultState: StateFlow<VaultUiState> = vaultRepository.observeFinds(currentUserId)
        .map<List<ThriftFind>, VaultUiState> { VaultUiState.Success(it) }
        .catch { error ->
            val firestoreError = generateSequence(error) { it.cause }
                .filterIsInstance<FirebaseFirestoreException>()
                .firstOrNull()
            if (firestoreError == null && error is CancellationException) throw error
            val rootError = firestoreError ?: error
            Log.w(TAG, "Error observing vault finds", rootError)
            emit(VaultUiState.Error(rootError.localizedMessage ?: "Failed to load saved finds."))
        }
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS),
            initialValue = VaultUiState.Loading
        )

    fun onPhotoSelected(bitmap: Bitmap) {
        _selectedBitmap.value = bitmap
        _scanState.value = ScanUiState.Idle
        _savedItemIndices.value = emptySet()
        analyzeSelectedPhoto()
    }

    fun onUserCluesChange(clues: String) {
        _userClues.value = clues.take(240)
    }

    fun onDetectMultipleChange(enabled: Boolean) {
        _detectMultipleItems.value = enabled
    }

    fun analyzeSelectedPhoto() {
        val bitmap = _selectedBitmap.value ?: return
        viewModelScope.launch {
            _scanState.value = ScanUiState.Analyzing
            _savedItemIndices.value = emptySet()
            val result = aiRepository.analyzePhoto(
                bitmap = bitmap,
                userClues = _userClues.value,
                detectMultipleItems = _detectMultipleItems.value
            )
            result.fold(
                onSuccess = { items ->
                    _scanState.value = ScanUiState.Success(items = items, selectedIndex = 0)
                },
                onFailure = { error ->
                    _scanState.value = ScanUiState.Error(
                        error.localizedMessage ?: "Unable to analyze photo right now."
                    )
                }
            )
        }
    }

    fun selectAnalyzedItem(index: Int) {
        val current = _scanState.value as? ScanUiState.Success ?: return
        if (index in current.items.indices) {
            _scanState.value = current.copy(selectedIndex = index)
        }
    }

    fun clearScan() {
        _selectedBitmap.value = null
        _userClues.value = ""
        _scanState.value = ScanUiState.Idle
        _savedItemIndices.value = emptySet()
    }

    fun saveAnalyzedItemToVault(index: Int) {
        val current = _scanState.value as? ScanUiState.Success ?: return
        val item = current.items.getOrNull(index) ?: return
        if (_isSavingFind.value) return

        viewModelScope.launch {
            _isSavingFind.value = true
            val find = ThriftFind.fromAnalyzedResult(
                result = item,
                userId = currentUserId,
                notes = _userClues.value
            )
            val result = vaultRepository.saveFind(
                userId = currentUserId,
                find = find,
                localBitmap = _selectedBitmap.value
            )
            _isSavingFind.value = false
            result.fold(
                onSuccess = {
                    _savedItemIndices.update { it + index }
                    _actionMessage.value = "Saved \"${item.itemName}\" to your Vault."
                },
                onFailure = { err ->
                    _actionMessage.value = err.localizedMessage ?: "Failed to save find to Vault."
                }
            )
        }
    }

    fun loadAnalyzedItemIntoResell(item: AnalyzedItemResult) {
        _resellState.update {
            ResellToolState(
                linkedFindId = null,
                linkedFindStatus = null,
                itemName = item.itemName,
                makerOrBrand = item.makerOrBrand,
                specs = item.dimensionsOrSpecs,
                baseFairMarketValueInput = item.estimatedValueMid.toInt().coerceAtLeast(1).toString(),
                purchaseCostInput = it.purchaseCostInput,
                condition = item.suggestedCondition,
                channel = it.channel
            )
        }
    }

    fun loadVaultFindIntoResell(find: ThriftFind) {
        _resellState.value = ResellToolState(
            linkedFindId = find.id,
            linkedFindStatus = find.statusEnum(),
            itemName = find.itemName,
            makerOrBrand = find.makerOrBrand,
            specs = find.dimensionsOrSpecs,
            baseFairMarketValueInput = find.estimatedValueMid.toInt().coerceAtLeast(1).toString(),
            purchaseCostInput = if (find.purchaseCost > 0.0) find.purchaseCost.toInt().toString() else "",
            condition = find.conditionEnum(),
            channel = find.channelEnum()
        )
    }

    fun updateResellItemName(name: String) {
        _resellState.update {
            it.copy(itemName = name.take(140), pitchState = ResellPitchUiState.Idle, lookupError = null)
        }
    }

    fun updateResellBaseValue(value: String) {
        val filtered = value.filter { it.isDigit() || it == '.' }.take(9)
        _resellState.update {
            it.copy(baseFairMarketValueInput = filtered, pitchState = ResellPitchUiState.Idle)
        }
    }

    fun updateResellPurchaseCost(cost: String) {
        val filtered = cost.filter { it.isDigit() || it == '.' }.take(9)
        _resellState.update { it.copy(purchaseCostInput = filtered) }
    }

    fun updateResellCondition(condition: ItemCondition) {
        _resellState.update {
            it.copy(condition = condition, pitchState = ResellPitchUiState.Idle)
        }
    }

    fun updateResellChannel(channel: ResellChannel) {
        _resellState.update {
            it.copy(channel = channel, pitchState = ResellPitchUiState.Idle)
        }
    }

    fun estimateResellItemByName() {
        val query = _resellState.value.itemName.trim()
        if (query.length < 3) {
            _resellState.update { it.copy(lookupError = "Enter at least 3 characters (e.g. 'Le Creuset Dutch Oven').") }
            return
        }
        viewModelScope.launch {
            _resellState.update { it.copy(isLookingUpValue = true, lookupError = null) }
            val result = aiRepository.estimateByDescription(query)
            result.fold(
                onSuccess = { analyzed ->
                    _resellState.update {
                        it.copy(
                            isLookingUpValue = false,
                            linkedFindId = null,
                            linkedFindStatus = null,
                            itemName = analyzed.itemName,
                            makerOrBrand = analyzed.makerOrBrand,
                            specs = analyzed.dimensionsOrSpecs,
                            baseFairMarketValueInput = analyzed.estimatedValueMid.toInt().coerceAtLeast(1).toString(),
                            condition = analyzed.suggestedCondition,
                            pitchState = ResellPitchUiState.Idle
                        )
                    }
                },
                onFailure = { error ->
                    _resellState.update {
                        it.copy(
                            isLookingUpValue = false,
                            lookupError = error.localizedMessage ?: "Value lookup failed."
                        )
                    }
                }
            )
        }
    }

    fun generateResellPitch() {
        val current = _resellState.value
        val name = current.itemName.ifBlank { "Vintage Thrift Item" }
        val rec = current.activeRecommendation
        viewModelScope.launch {
            _resellState.update { it.copy(pitchState = ResellPitchUiState.Loading) }
            val result = aiRepository.generateResellPitch(
                itemName = name,
                makerOrBrand = current.makerOrBrand.ifBlank { "Vintage / Unmarked" },
                specs = current.specs,
                condition = current.condition,
                channel = current.channel,
                recommendedPrice = rec.listPrice
            )
            result.fold(
                onSuccess = { pitch ->
                    _resellState.update { it.copy(pitchState = ResellPitchUiState.Success(pitch)) }
                },
                onFailure = { error ->
                    _resellState.update {
                        it.copy(
                            pitchState = ResellPitchUiState.Error(
                                error.localizedMessage ?: "Failed to generate listing pitch."
                            )
                        )
                    }
                }
            )
        }
    }

    fun saveResellPlanToLinkedFind() {
        val current = _resellState.value
        val findId = current.linkedFindId ?: return
        if (current.linkedFindStatus == FindStatus.SOLD) {
            _actionMessage.value = "Sold finds are archived and locked from price edits."
            return
        }
        val rec = current.activeRecommendation
        viewModelScope.launch {
            val result = vaultRepository.updateResellPlan(
                userId = currentUserId,
                findId = findId,
                condition = current.condition,
                channel = current.channel,
                recommendedAskPrice = rec.listPrice,
                purchaseCost = current.parsedPurchaseCost
            )
            result.fold(
                onSuccess = {
                    _actionMessage.value = "Updated reselling plan on saved find."
                },
                onFailure = { err ->
                    _actionMessage.value = err.localizedMessage ?: "Failed to update reselling plan."
                }
            )
        }
    }

    fun onVaultSearchChange(query: String) {
        _vaultSearchQuery.value = query
    }

    fun onVaultStatusFilterChange(status: FindStatus?) {
        _vaultStatusFilter.value = status
    }

    fun updateFindStatus(findId: String, status: FindStatus) {
        viewModelScope.launch {
            val result = vaultRepository.updateStatus(currentUserId, findId, status)
            result.fold(
                onSuccess = {
                    _actionMessage.value = "Marked find as ${status.label}."
                },
                onFailure = { err ->
                    _actionMessage.value = err.localizedMessage ?: "Could not update status."
                }
            )
        }
    }

    fun updateFindNotes(findId: String, notes: String) {
        viewModelScope.launch {
            val result = vaultRepository.updateNotes(currentUserId, findId, notes)
            result.fold(
                onSuccess = {
                    _actionMessage.value = "Notes saved."
                },
                onFailure = { err ->
                    _actionMessage.value = err.localizedMessage ?: "Could not save notes."
                }
            )
        }
    }

    fun deleteFind(findId: String, onDeleted: () -> Unit = {}) {
        viewModelScope.launch {
            val result = vaultRepository.deleteFind(currentUserId, findId)
            result.fold(
                onSuccess = {
                    _actionMessage.value = "Removed find from Vault."
                    onDeleted()
                },
                onFailure = { err ->
                    _actionMessage.value = err.localizedMessage ?: "Failed to delete find."
                }
            )
        }
    }

    fun clearActionMessage() {
        _actionMessage.value = null
    }

    private companion object {
        const val TAG = "ThriftVM"
        const val STOP_TIMEOUT_MILLIS = 5000L
    }
}
