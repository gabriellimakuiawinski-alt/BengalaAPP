package com.example.access.assistant

import com.example.access.ai.AiClient
import com.example.access.ai.AiMessage
import com.example.access.ai.AnalysisException
import com.example.access.backend.ChatMessage

/**
 * Conversa de voz/texto com o assistente dentro do app. Não abre outro app:
 * usa a mesma camada de IA do restante do ACCESS.
 *
 * Funciona de dois jeitos:
 *  - sem imagem: IA de chat comum;
 *  - com a última foto: perguntas sobre o ambiente analisado ("mais detalhes", "o que tem à direita?").
 *    A descrição já feita entra no começo da conversa, para a IA não repetir e manter o contexto.
 */
internal class AssistantChat(private val ai: AiClient) {

    /**
     * Bloqueia. Sempre devolve um texto pronto para mostrar e falar, mesmo em caso de erro.
     * [onSentence] recebe cada frase assim que ela chega (para a voz começar antes do fim).
     */
    fun ask(
        history: List<ChatMessage>,
        imageJpeg: ByteArray?,
        sceneDescription: String?,
        onSentence: ((String) -> Unit)? = null
    ): String = try {
        val messages = history.map { AiMessage(it.fromUser, it.text) }
        val withScene = if (imageJpeg != null && !sceneDescription.isNullOrBlank()) {
            listOf(
                AiMessage(true, "Descreva o ambiente que a câmera da bengala está vendo."),
                AiMessage(false, sceneDescription)
            ) + messages
        } else messages
        ai.chat(withScene, imageJpeg, onSentence)
    } catch (e: AnalysisException) {
        e.message ?: "Não consegui responder agora."
    } catch (e: Exception) {
        "Não consegui responder agora. Verifique a internet e tente de novo."
    }

    /** Tira símbolos de formatação que a voz leria em voz alta. */
    fun cleanForSpeech(text: String): String = text.replace(Regex("[*_#`]+"), "")
}
