package com.example.access.backend

import android.graphics.Bitmap

/*
 * CONTRATO ENTRE FRONT END (pacote ui) E O RESTO DO APP.
 *
 * O front end só pode importar ESTE arquivo. Enquanto o contrato não mudar, a interface pode
 * ser redesenhada à vontade sem tocar em Bluetooth, IA, voz, histórico ou Maps.
 *  - AccessUiState : tudo o que a interface precisa MOSTRAR
 *  - AccessActions : tudo o que a interface pode PEDIR
 */

data class HistoryItem(val title: String, val date: String, val text: String)

/** Forma de ir até o destino. [label] aparece na tela; [spoken] é falado pela voz do app. */
enum class TravelMode(val label: String, val spoken: String) {
    WALKING("A pé", "a pé"),
    TRANSIT("Transporte público", "de transporte público"),
    DRIVING("Carro", "de carro"),
    BICYCLING("Bicicleta", "de bicicleta")
}

/** Velocidade da voz do app. */
enum class SpeechRate(val label: String, val value: Float) {
    SLOW("Lenta", 0.8f),
    NORMAL("Normal", 1.0f),
    FAST("Rápida", 1.3f),
    VERY_FAST("Muito rápida", 1.6f)
}

/**
 * Quanto girar a foto da bengala antes de mostrar e analisar (sentido horário).
 * A câmera pode ficar deitada dentro da bengala; isto deixa a foto em pé.
 */
enum class PhotoRotation(val label: String, val degrees: Int) {
    NONE("Não girar", 0),
    RIGHT("Direita", 90),
    UPSIDE_DOWN("De ponta-cabeça", 180),
    LEFT("Esquerda", 270)
}

/** Em que etapa está a análise do ambiente. */
enum class AnalysisStage { IDLE, REQUESTING, RECEIVING, ANALYZING }

data class AppSettings(
    val voiceEnabled: Boolean = true,
    val autoConnect: Boolean = true,
    val largeText: Boolean = false,
    val travelMode: TravelMode = TravelMode.WALKING,
    val highContrast: Boolean = false,
    /** Vibrações curtas ao capturar, concluir ou falhar. */
    val haptics: Boolean = true,
    /** Falar "Bengala conectada/desconectada" quando o estado mudar. */
    val announceConnection: Boolean = true,
    /** Pede à IA uma descrição um pouco mais completa. */
    val detailedAnalysis: Boolean = false,
    val speechRate: SpeechRate = SpeechRate.NORMAL,
    /** Padrão: girar para a esquerda, como a câmera está montada na bengala. */
    val photoRotation: PhotoRotation = PhotoRotation.LEFT,
    /** Procura sozinho uma versão nova no GitHub ao abrir o app. */
    val autoCheckUpdates: Boolean = true
)

/** Quais chaves de IA estão configuradas. As chaves em si nunca vão para a interface. */
data class AiKeyStatus(val nvidia: Boolean = false, val gemini: Boolean = false)

/** Versão nova publicada no GitHub. */
data class AppUpdate(val versionName: String, val versionCode: Int, val notes: String)

/** Situação da atualização do app. */
data class UpdateState(
    val currentVersion: String = "",
    val available: AppUpdate? = null,
    /** Texto curto do que está acontecendo ("Procurando...", "Baixando 40%"...). Vazio = nada. */
    val status: String = "",
    val busy: Boolean = false
)

/** Última imagem enviada para análise, guardada só no celular. */
data class LastImage(val bitmap: Bitmap, val capturedAt: String, val analysis: String)

/** Mensagem da conversa com o assistente. */
data class ChatMessage(val fromUser: Boolean, val text: String, val withImage: Boolean = false)

data class AccessUiState(
    val connectionStatus: String = "Iniciando conexão...",
    val isConnected: Boolean = false,
    val stage: AnalysisStage = AnalysisStage.IDLE,
    val lastAnalysis: String = "",
    val lastImage: LastImage? = null,
    val history: List<HistoryItem> = emptyList(),
    val settings: AppSettings = AppSettings(),
    val lastDestination: String = "",
    /** Permissão "Exibir sobre outros apps" (usada para voltar ao ACCESS depois do Maps). */
    val overlayGranted: Boolean = false,
    val assistantMessages: List<ChatMessage> = emptyList(),
    val assistantBusy: Boolean = false,
    /**
     * Se verdadeiro, as perguntas ao assistente vão junto com a última imagem (perguntas sobre o
     * ambiente). Liga sozinho a cada análise e desliga sozinho alguns minutos depois.
     */
    val assistantUseImage: Boolean = false,
    val aiKeys: AiKeyStatus = AiKeyStatus(),
    val update: UpdateState = UpdateState()
)

/** Eventos pontuais que o back end pede ao "shell" (MainActivity) para executar. */
sealed interface AccessEvent {
    data class ShowMessage(val message: String) : AccessEvent
    data class LaunchSpeechRecognizer(val prompt: String) : AccessEvent
}

interface AccessActions {
    // Bengala e análise
    fun requestAnalysis()
    fun reconnect()
    fun repeatLastAnalysis()
    /** Pede mais detalhes do último ambiente analisado (mesma foto, sem tirar outra). */
    fun askMoreDetails()
    /** Ouve uma pergunta por voz sobre o último ambiente analisado. */
    fun startVoiceSceneQuestion()

    // Voz
    fun speakText(text: String)
    fun stopSpeaking()

    // Rotas
    fun startVoiceRoute()
    fun openRoute(destination: String)
    fun setTravelMode(mode: TravelMode)
    fun openGoogleMaps()
    fun openOverlaySettings()

    // Assistente dentro do app
    fun startVoiceAssistant()
    fun askAssistant(text: String)
    fun setAssistantUseImage(enabled: Boolean)
    fun clearAssistantChat()

    // Dados e configurações
    fun clearHistory()
    fun clearLastImage()
    fun setVoiceEnabled(enabled: Boolean)
    fun setAutoConnect(enabled: Boolean)
    fun setLargeText(enabled: Boolean)
    fun setHighContrast(enabled: Boolean)
    fun setHaptics(enabled: Boolean)
    fun setAnnounceConnection(enabled: Boolean)
    fun setDetailedAnalysis(enabled: Boolean)
    fun setSpeechRate(rate: SpeechRate)
    fun setPhotoRotation(rotation: PhotoRotation)

    // Inteligência artificial: null mantém a chave atual, texto vazio apaga.
    fun saveAiKeys(nvidia: String?, gemini: String?)

    // Atualização pelo GitHub
    fun checkForUpdate()
    fun installUpdate()
    fun setAutoCheckUpdates(enabled: Boolean)
}
