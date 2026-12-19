package com.bazassistant.app.ui

/** Immutable state of the main assistant pipeline. */
sealed interface AssistantUiState {
    data object LoadingModel : AssistantUiState
    data object Idle : AssistantUiState
    data class Listening(val level: Float) : AssistantUiState {
        init { require(level in 0f..1f) }
    }
    data object Recognizing : AssistantUiState
    data object RunningLocal : AssistantUiState
    data object AskingCloud : AssistantUiState
    data object Speaking : AssistantUiState
    data class Error(val kind: AssistantErrorKind, val message: String) : AssistantUiState
}

enum class AssistantErrorKind { PERMISSION, MODEL, MICROPHONE, ASR, CLOUD, INTERNAL }

sealed interface AssistantUiEvent {
    data object ModelReady : AssistantUiEvent
    data object ModelMissing : AssistantUiEvent
    data class LevelChanged(val level: Float) : AssistantUiEvent
    data object SpeechEnded : AssistantUiEvent
    data object TranscriptReady : AssistantUiEvent
    data object LocalCommandStarted : AssistantUiEvent
    data object CloudStarted : AssistantUiEvent
    data object OutputStarted : AssistantUiEvent
    data object OutputFinished : AssistantUiEvent
    data object Reset : AssistantUiEvent
    data class Failed(val kind: AssistantErrorKind, val message: String) : AssistantUiEvent
}

/** Pure reducer: no Android dependencies, deterministic and unit-testable. */
object AssistantUiReducer {
    fun reduce(current: AssistantUiState, event: AssistantUiEvent): AssistantUiState = when (event) {
        AssistantUiEvent.ModelReady -> AssistantUiState.Idle
        AssistantUiEvent.ModelMissing -> AssistantUiState.Error(
            AssistantErrorKind.MODEL, "Модель GigaAM-v4 или Silero VAD не установлена."
        )
        is AssistantUiEvent.LevelChanged -> if (current is AssistantUiState.Listening) {
            AssistantUiState.Listening(event.level.coerceIn(0f, 1f))
        } else current
        AssistantUiEvent.SpeechEnded -> AssistantUiState.Recognizing
        AssistantUiEvent.TranscriptReady -> AssistantUiState.RunningLocal
        AssistantUiEvent.LocalCommandStarted -> AssistantUiState.RunningLocal
        AssistantUiEvent.CloudStarted -> AssistantUiState.AskingCloud
        AssistantUiEvent.OutputStarted -> AssistantUiState.Speaking
        AssistantUiEvent.OutputFinished, AssistantUiEvent.Reset -> AssistantUiState.Idle
        is AssistantUiEvent.Failed -> AssistantUiState.Error(event.kind, event.message)
    }
}
