package io.github.mtbarr.orch.util

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class ColorResolverTest {

    @Test
    fun `resolve exact Portuguese color names`() {
        assertEquals("#E74C3C", ColorResolver.resolveToHex("vermelho"))
        assertEquals("#3498DB", ColorResolver.resolveToHex("azul"))
        assertEquals("#2ECC71", ColorResolver.resolveToHex("verde"))
        assertEquals("#9B59B6", ColorResolver.resolveToHex("roxo"))
        assertEquals("#E67E22", ColorResolver.resolveToHex("laranja"))
        assertEquals("#E91E63", ColorResolver.resolveToHex("rosa"))
        assertEquals("#F1C40F", ColorResolver.resolveToHex("amarelo"))
        assertEquals("#FFFFFF", ColorResolver.resolveToHex("branco"))
        assertEquals("#010101", ColorResolver.resolveToHex("preto"))
        assertEquals("#95A5A6", ColorResolver.resolveToHex("cinza"))
        assertEquals("#1ABC9C", ColorResolver.resolveToHex("ciano"))
        assertEquals("#F1C40F", ColorResolver.resolveToHex("dourado"))
        assertEquals("#95A5A6", ColorResolver.resolveToHex("prata"))
    }

    @Test
    fun `resolve exact English color names`() {
        assertEquals("#E74C3C", ColorResolver.resolveToHex("red"))
        assertEquals("#3498DB", ColorResolver.resolveToHex("blue"))
        assertEquals("#2ECC71", ColorResolver.resolveToHex("green"))
        assertEquals("#9B59B6", ColorResolver.resolveToHex("purple"))
        assertEquals("#E67E22", ColorResolver.resolveToHex("orange"))
        assertEquals("#E91E63", ColorResolver.resolveToHex("pink"))
        assertEquals("#F1C40F", ColorResolver.resolveToHex("yellow"))
        assertEquals("#FFFFFF", ColorResolver.resolveToHex("white"))
        assertEquals("#010101", ColorResolver.resolveToHex("black"))
        assertEquals("#95A5A6", ColorResolver.resolveToHex("gray"))
        assertEquals("#95A5A6", ColorResolver.resolveToHex("grey"))
        assertEquals("#1ABC9C", ColorResolver.resolveToHex("cyan"))
        assertEquals("#F1C40F", ColorResolver.resolveToHex("gold"))
        assertEquals("#95A5A6", ColorResolver.resolveToHex("silver"))
    }

    @Test
    fun `resolve with case insensitivity`() {
        assertEquals("#E74C3C", ColorResolver.resolveToHex("Vermelho"))
        assertEquals("#3498DB", ColorResolver.resolveToHex("AZUL"))
        assertEquals("#2ECC71", ColorResolver.resolveToHex("VerDe"))
        assertEquals("#9B59B6", ColorResolver.resolveToHex("PURPLE"))
    }

    @Test
    fun `resolve dark and light variants`() {
        assertEquals("#992D22", ColorResolver.resolveToHex("vermelho escuro"))
        assertEquals("#206694", ColorResolver.resolveToHex("azul escuro"))
        assertEquals("#1F8B4C", ColorResolver.resolveToHex("verde escuro"))
        assertEquals("#71368A", ColorResolver.resolveToHex("roxo escuro"))
        assertEquals("#A84300", ColorResolver.resolveToHex("laranja escuro"))
        assertEquals("#E74C3C", ColorResolver.resolveToHex("vermelho claro"))
        assertEquals("#3498DB", ColorResolver.resolveToHex("azul claro"))
        assertEquals("#2ECC71", ColorResolver.resolveToHex("verde claro"))
        assertEquals("#F47FFF", ColorResolver.resolveToHex("rosa claro"))
        assertEquals("#7F8C8D", ColorResolver.resolveToHex("cinza escuro"))
    }

    @Test
    fun `pass through already valid hex`() {
        assertEquals("#FF5733", ColorResolver.resolveToHex("#FF5733"))
        assertEquals("#aabbcc", ColorResolver.resolveToHex("#aabbcc"))
        assertEquals("#AABBCC", ColorResolver.resolveToHex("#AABBCC"))
    }

    @Test
    fun `pass through hex without hash prefix`() {
        assertEquals("#ff5733", ColorResolver.resolveToHex("ff5733"))
        assertEquals("#aabbcc", ColorResolver.resolveToHex("aabbcc"))
    }

    @Test
    fun `throw on unrecognized color`() {
        val ex = assertFailsWith<IllegalArgumentException> {
            ColorResolver.resolveToHex("cor inexistente 123")
        }
        assertTrue(ex.message?.contains("Cor nao reconhecida") == true)
    }

    @Test
    fun `throw on empty input`() {
        val ex = assertFailsWith<IllegalArgumentException> {
            ColorResolver.resolveToHex("")
        }
        assertTrue(ex.message?.contains("Cor nao reconhecida") == true)
    }

    @Test
    fun `resolve via substring match for variants not in exact map`() {
        val result = ColorResolver.resolveToHex("dark")
        assertTrue(result.startsWith("#"), "Expected hex string but got: $result")
    }
}