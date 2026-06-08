package io.github.mtbarr.orch.util

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ResultMappingTest {

    @Test
    fun `toPromptResult extracts success result message`() {
        val map = mapOf("status" to "success", "result" to "Canal criado: #geral")
        val result = map.toPromptResult()
        assertEquals("Canal criado: #geral", result.message)
        assertNull(result.pendingDeleteAction)
        assertNull(result.pendingRoleReorderAction)
        assertTrue(result.cacheable)
    }

    @Test
    fun `toPromptResult extracts error message`() {
        val map = mapOf("status" to "error", "error" to "Cargo nao encontrado")
        val result = map.toPromptResult()
        assertEquals("Erro: Cargo nao encontrado", result.message)
    }

    @Test
    fun `toPromptResult uses fallback when no result or error key`() {
        val map = mapOf("status" to "success")
        val result = map.toPromptResult()
        assertEquals("Pedido processado.", result.message)
    }

    @Test
    fun `toPromptResult is not cacheable when confirmation pending`() {
        val map = mapOf("status" to "success", "result" to "Feito")
        val result = map.toPromptResult(cacheable = true)
        assertTrue(result.cacheable, "Should be cacheable with no confirmation pending")
    }

    @Test
    fun `toPromptResult with explicit cacheable false`() {
        val map = mapOf("status" to "success", "result" to "Feito")
        val result = map.toPromptResult(cacheable = false)
        assertFalse(result.cacheable)
    }

    @Test
    fun `resultText extracts result value`() {
        val map = mapOf("status" to "success", "result" to "Categoria criada")
        assertEquals("Categoria criada", map.resultText())
    }

    @Test
    fun `resultText extracts error value`() {
        val map = mapOf("status" to "error", "error" to "Permissao negada")
        assertEquals("Erro: Permissao negada", map.resultText())
    }

    @Test
    fun `resultText uses fallback for missing keys`() {
        assertEquals("Processado.", emptyMap<String, String>().resultText())
    }
}