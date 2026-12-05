package com.dairoroberto.felicitywatch.ui.events

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.dairoroberto.felicitywatch.data.repository.SystemEventsRepository
import com.dairoroberto.felicitywatch.domain.events.IncidentExplanation
import com.dairoroberto.felicitywatch.domain.events.SystemEvent
import com.dairoroberto.felicitywatch.domain.usecase.describeMonitoringError
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import javax.inject.Inject

sealed interface EventsUiState {
    data object Loading : EventsUiState
    data class Error(val message: String) : EventsUiState
    data class Loaded(val result: SystemEventsRepository.EventsResult, val refreshing: Boolean = false) : EventsUiState
}

@HiltViewModel
class EventsViewModel @Inject constructor(
    private val repository: SystemEventsRepository
) : ViewModel() {

    private val _state = MutableStateFlow<EventsUiState>(
        repository.cachedResult()?.let { EventsUiState.Loaded(it, refreshing = true) } ?: EventsUiState.Loading
    )
    val state: StateFlow<EventsUiState> = _state.asStateFlow()

    init {
        refresh()
    }

    fun refresh() {
        val current = _state.value
        if (current is EventsUiState.Loaded) _state.value = current.copy(refreshing = true)
        viewModelScope.launch {
            _state.value = try {
                EventsUiState.Loaded(repository.loadEvents())
            } catch (e: Exception) {
                // Si ya había una lista, se conserva: un fallo de red al
                // refrescar no debe borrar lo que el usuario estaba viendo.
                (current as? EventsUiState.Loaded)?.copy(refreshing = false)
                    ?: EventsUiState.Error(describeMonitoringError(e))
            }
        }
    }
}

sealed interface EventDetailUiState {
    data object Loading : EventDetailUiState
    data class NotFound(val message: String) : EventDetailUiState
    /** [explanation] null mientras se lee el historial de Felicity. */
    data class Loaded(val event: SystemEvent, val explanation: IncidentExplanation?) : EventDetailUiState
}

@HiltViewModel
class EventDetailViewModel @Inject constructor(
    private val repository: SystemEventsRepository,
    savedStateHandle: SavedStateHandle
) : ViewModel() {

    private val eventId: String = savedStateHandle.get<String>(ARG_EVENT_ID).orEmpty()

    private val _state = MutableStateFlow<EventDetailUiState>(EventDetailUiState.Loading)
    val state: StateFlow<EventDetailUiState> = _state.asStateFlow()

    init {
        viewModelScope.launch {
            // Tras matar el proceso no hay lista en memoria: se vuelve a pedir.
            val event = repository.cachedEvent(eventId)
                ?: runCatching { repository.loadEvents() }.getOrNull()?.events?.firstOrNull { it.id == eventId }
            if (event == null) {
                _state.value = EventDetailUiState.NotFound("No se encontró este evento. Puede que ya tenga más de 30 días.")
                return@launch
            }
            _state.value = EventDetailUiState.Loaded(event, null)
            val explanation = try {
                repository.explain(event)
            } catch (e: Exception) {
                com.dairoroberto.felicitywatch.domain.events.EventAnalyzer.explain(event, emptyList(), emptyList(), batteryHadAlarms = false)
            }
            _state.value = EventDetailUiState.Loaded(event, explanation)
        }
    }

    companion object {
        const val ARG_EVENT_ID = "eventId"
    }
}
