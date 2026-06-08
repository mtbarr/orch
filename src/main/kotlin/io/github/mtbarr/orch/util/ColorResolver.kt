package io.github.mtbarr.orch.util

object ColorResolver {
    private val colorMap = mapOf(
        "vermelho" to "#E74C3C", "vermelho escuro" to "#992D22", "vermelho claro" to "#E74C3C",
        "azul" to "#3498DB", "azul escuro" to "#206694", "azul claro" to "#3498DB",
        "verde" to "#2ECC71", "verde escuro" to "#1F8B4C", "verde claro" to "#2ECC71",
        "roxo" to "#9B59B6", "roxo escuro" to "#71368A",
        "laranja" to "#E67E22", "laranja escuro" to "#A84300",
        "rosa" to "#E91E63", "rosa escuro" to "#AD1457", "rosa claro" to "#F47FFF",
        "amarelo" to "#F1C40F", "amarelo escuro" to "#C27C0E",
        "branco" to "#FFFFFF", "preto" to "#010101", "cinza" to "#95A5A6", "cinza escuro" to "#7F8C8D",
        "ciano" to "#1ABC9C", "dourado" to "#F1C40F", "prata" to "#95A5A6",
        "red" to "#E74C3C", "blue" to "#3498DB", "green" to "#2ECC71", "purple" to "#9B59B6",
        "orange" to "#E67E22", "pink" to "#E91E63", "yellow" to "#F1C40F", "white" to "#FFFFFF",
        "black" to "#010101", "gray" to "#95A5A6", "grey" to "#95A5A6", "cyan" to "#1ABC9C",
        "gold" to "#F1C40F", "silver" to "#95A5A6"
    )

    fun resolveToHex(input: String): String {
        val cleaned = input.trim().lowercase().removePrefix("#")
        if (cleaned.length == 6 && cleaned.all { it.isDigit() || it in 'a'..'f' }) {
            return "#$cleaned"
        }
        val match = colorMap[cleaned] ?: colorMap.entries.firstOrNull { cleaned.contains(it.key) }?.value
        return match ?: throw IllegalArgumentException("Cor nao reconhecida: `$input`. Use formato #RRGGBB ou nome valido (ex: azul, vermelho).")
    }
}