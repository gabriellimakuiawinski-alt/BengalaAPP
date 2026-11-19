package com.example.access.ai

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class StreamTextTest {

    @Test
    fun readsContentFromSseLine() {
        val line = """data: {"choices":[{"index":0,"delta":{"content":"Degrau à frente"}}]}"""
        assertEquals("Degrau à frente", sseDelta(line))
    }

    @Test
    fun ignoresDoneKeepAliveAndReasoning() {
        assertNull(sseDelta("data: [DONE]"))
        assertNull(sseDelta(": keep-alive"))
        assertNull(sseDelta(""))
        assertNull(sseDelta("""data: {"choices":[{"delta":{"reasoning_content":"pensando","content":null}}]}"""))
        assertNull(sseDelta("""data: {"choices":[{"delta":{"role":"assistant"}}]}"""))
        assertEquals(true, sseDone("data: [DONE]"))
    }

    @Test
    fun emitsSentencesAsTheyArrive() {
        val out = mutableListOf<String>()
        val stream = SentenceStream { out += it }
        listOf("Degrau ", "à frente, a cerca de 1,5 metro", ". Porta à ", "direita, a uns 3 metros.").forEach(stream::push)
        assertEquals(listOf("Degrau à frente, a cerca de 1,5 metro."), out)
        stream.finish()
        assertEquals(listOf("Degrau à frente, a cerca de 1,5 metro.", "Porta à direita, a uns 3 metros."), out)
        assertEquals("Degrau à frente, a cerca de 1,5 metro. Porta à direita, a uns 3 metros.", stream.text)
    }

    @Test
    fun doesNotCutDecimalsOrShortAbbreviations() {
        val out = mutableListOf<String>()
        val stream = SentenceStream { out += it }
        stream.push("Sr. Silva está a 2.5 metros da porta. Mais nada.")
        stream.finish()
        assertEquals(listOf("Sr. Silva está a 2.5 metros da porta.", "Mais nada."), out)
    }

    @Test
    fun dropsThinkBlocksEvenWhenSplitAcrossChunks() {
        val out = mutableListOf<String>()
        val stream = SentenceStream { out += it }
        listOf("<thi", "nk>raciocínio interno</th", "ink>Escada descendo ao centro, a cerca de 2 metros.").forEach(stream::push)
        stream.finish()
        assertEquals(listOf("Escada descendo ao centro, a cerca de 2 metros."), out)
    }

    @Test
    fun removesMarkdownSymbols() {
        val out = mutableListOf<String>()
        val stream = SentenceStream { out += it }
        stream.push("**Atenção**: carro estacionado à esquerda.")
        stream.finish()
        assertEquals(listOf("Atenção: carro estacionado à esquerda."), out)
    }
}
