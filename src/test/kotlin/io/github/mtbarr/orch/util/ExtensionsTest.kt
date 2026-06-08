package io.github.mtbarr.orch.util

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ExtensionsTest {

    @Test
    fun `splitNames splits by comma`() {
        val result = "azul, vermelho, verde".splitNames()
        assertEquals(listOf("azul", "vermelho", "verde"), result)
    }

    @Test
    fun `splitNames splits by newline`() {
        val result = "azul\nvermelho\nverde".splitNames()
        assertEquals(listOf("azul", "vermelho", "verde"), result)
    }

    @Test
    fun `splitNames handles mixed separators`() {
        val result = "azul, vermelho\nverde, roxo".splitNames()
        assertEquals(listOf("azul", "vermelho", "verde", "roxo"), result)
    }

    @Test
    fun `splitNames trims whitespace`() {
        val result = "  azul  ,  vermelho  , verde ".splitNames()
        assertEquals(listOf("azul", "vermelho", "verde"), result)
    }

    @Test
    fun `splitNames removes backtick and hash prefixes`() {
        val result = "`azul`, #vermelho, `verde`".splitNames()
        assertEquals(listOf("azul", "vermelho", "verde"), result)
    }

    @Test
    fun `splitNames deduplicates case insensitively`() {
        val result = "Azul, azul, AZUL, vermelho".splitNames()
        assertEquals(listOf("Azul", "vermelho"), result)
    }

    @Test
    fun `splitNames filters blank entries`() {
        val result = "azul, , , vermelho, ".splitNames()
        assertEquals(listOf("azul", "vermelho"), result)
    }

    @Test
    fun `splitNames returns empty list for blank input`() {
        assertEquals(emptyList(), "".splitNames())
        assertEquals(emptyList(), "   ".splitNames())
        assertEquals(emptyList(), " , , ".splitNames())
    }

    @Test
    fun `containsAny matches single needle`() {
        assertTrue("crie um canal de texto".containsAny("canal"))
    }

    @Test
    fun `containsAny matches one of multiple needles`() {
        assertTrue("crie um canal de texto".containsAny("cargo", "canal", "categoria"))
    }

    @Test
    fun `containsAny returns false when no needle matches`() {
        assertFalse("crie um canal de texto".containsAny("role", "ban", "cor"))
    }

    @Test
    fun `containsAny is case insensitive by default`() {
        assertTrue("Crie um CANAL de texto".containsAny("canal"))
        assertTrue("canal".containsAny("CANAL"))
    }

    @Test
    fun `containsAny with case sensitive matching`() {
        assertTrue("canal".containsAny("canal", ignoreCase = true))
        assertFalse("CANAL".containsAny("canal", ignoreCase = false))
    }

    @Test
    fun `containsAny handles multiple partial matches`() {
        assertTrue("editar cargo vermelho".containsAny("cargo", "cor", "edit"))
    }
}