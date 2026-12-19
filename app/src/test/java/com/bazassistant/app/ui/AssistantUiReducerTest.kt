package com.bazassistant.app.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AssistantUiReducerTest {
    @Test fun modelReadyMovesToIdle() {
        assertEquals(AssistantUiState.Idle, AssistantUiReducer.reduce(AssistantUiState.LoadingModel, AssistantUiEvent.ModelReady))
    }

    @Test fun levelIsClampedWhileListening() {
        assertEquals(AssistantUiState.Listening(1f), AssistantUiReducer.reduce(AssistantUiState.Listening(0.2f), AssistantUiEvent.LevelChanged(2f)))
        assertEquals(AssistantUiState.Idle, AssistantUiReducer.reduce(AssistantUiState.Idle, AssistantUiEvent.LevelChanged(0.8f)))
    }

    @Test fun pipelineTransitions() {
        var state: AssistantUiState = AssistantUiState.Listening(0.6f)
        state = AssistantUiReducer.reduce(state, AssistantUiEvent.SpeechEnded)
        assertEquals(AssistantUiState.Recognizing, state)
        state = AssistantUiReducer.reduce(state, AssistantUiEvent.TranscriptReady)
        assertEquals(AssistantUiState.RunningLocal, state)
        state = AssistantUiReducer.reduce(state, AssistantUiEvent.CloudStarted)
        assertEquals(AssistantUiState.AskingCloud, state)
        state = AssistantUiReducer.reduce(state, AssistantUiEvent.OutputStarted)
        assertEquals(AssistantUiState.Speaking, state)
        state = AssistantUiReducer.reduce(state, AssistantUiEvent.OutputFinished)
        assertEquals(AssistantUiState.Idle, state)
    }

    @Test fun errorsRetainKindAndMessage() {
        val error = AssistantUiState.Error(AssistantErrorKind.ASR, "decode failed")
        assertEquals(error, AssistantUiReducer.reduce(AssistantUiState.Recognizing, AssistantUiEvent.Failed(AssistantErrorKind.ASR, "decode failed")))
        assertTrue(AssistantUiReducer.reduce(AssistantUiState.LoadingModel, AssistantUiEvent.ModelMissing) is AssistantUiState.Error)
    }
}
