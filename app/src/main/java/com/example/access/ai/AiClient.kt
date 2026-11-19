package com.example.access.ai

/** Erro com mensagem já pronta para ser lida ao usuário. */
internal class AnalysisException(message: String) : Exception(message)

/** Mensagem de uma conversa, no formato que a camada de IA entende (sem depender da interface). */
internal class AiMessage(val fromUser: Boolean, val text: String)

/**
 * Contrato da inteligência artificial. O resto do app só conhece esta interface:
 * trocar NVIDIA, Gemini ou OpenRouter (ou usar um backend próprio) não afeta Bluetooth nem telas.
 * As funções bloqueiam; chame-as fora da thread principal.
 *
 * [onSentence]: quem suporta streaming (NVIDIA) entrega cada frase assim que ela fica pronta,
 * para a voz começar antes de a resposta inteira chegar. Quem não suporta simplesmente não chama;
 * o retorno é sempre o texto completo.
 */
internal interface AiClient {
    /** Descreve o ambiente da foto. Lança [AnalysisException] com mensagem pronta para o usuário. */
    fun describe(jpeg: ByteArray, detailed: Boolean, onSentence: ((String) -> Unit)? = null): String

    /** [history] termina com a pergunta nova. A imagem só acompanha a última pergunta. */
    fun chat(history: List<AiMessage>, imageJpeg: ByteArray?, onSentence: ((String) -> Unit)? = null): String
}

/**
 * Usa [primary] e, se ele falhar antes de falar qualquer frase, tenta [backup].
 * Ex.: NVIDIA como principal e Gemini como reserva quando o limite gratuito acabar.
 */
internal class FallbackAiClient(private val primary: AiClient, private val backup: AiClient) : AiClient {

    override fun describe(jpeg: ByteArray, detailed: Boolean, onSentence: ((String) -> Unit)?): String =
        tryBoth(onSentence,
            first = { cb -> primary.describe(jpeg, detailed, cb) },
            second = { backup.describe(jpeg, detailed, onSentence) })

    override fun chat(history: List<AiMessage>, imageJpeg: ByteArray?, onSentence: ((String) -> Unit)?): String =
        tryBoth(onSentence,
            first = { cb -> primary.chat(history, imageJpeg, cb) },
            second = { backup.chat(history, imageJpeg, onSentence) })

    private fun tryBoth(
        onSentence: ((String) -> Unit)?,
        first: (((String) -> Unit)?) -> String,
        second: () -> String
    ): String {
        var spoke = false
        val tracked: ((String) -> Unit)? = onSentence?.let { cb -> { s: String -> spoke = true; cb(s) } }
        return try {
            first(tracked)
        } catch (e: AnalysisException) {
            // Se a pessoa já ouviu parte da resposta, repetir com outra IA só confundiria.
            if (spoke) throw e
            try { second() } catch (_: AnalysisException) { throw e }
        }
    }
}
