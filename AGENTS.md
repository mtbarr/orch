# Instruções para o Agente

- Nunca execute comandos Gradle neste projeto.
- Não compile, construa (build), teste ou execute tarefas do Gradle.
- Não execute comandos como `gradle`, `./gradlew`, `gradlew.bat`, `./gradlew.bat`, `gradle test`, `gradle build`, `gradle run` ou tarefas do Gradle geradas pela IDE.
- Se a verificação normalmente exigisse o Gradle, informe que ela foi intencionalmente ignorada porque o usuário não deseja que comandos do Gradle sejam executados.

---

# Documentação do Projeto Orch

O **Orch** é um bot de administração de servidores Discord que traduz comandos em linguagem natural (português brasileiro) em operações na API do Discord via LLM-powered tool calling. Um admin digita algo como "crie um canal de texto chamado anúncios" e o bot executa.

## Arquitetura

```
┌─────────────────────────────────────────────────────────────────┐
│                        Discord Gateway                          │
│  (slash commands, button interactions, mensagens de sessão)     │
└──────┬──────────────┬──────────────┬────────────────────────────┘
       │              │              │
       ▼              ▼              ▼
┌──────────┐  ┌──────────────┐  ┌──────────────────┐
│  Slash   │  │   Button     │  │  Session Channel │
│ Commands │  │  Interaction │  │     Messages      │
└────┬─────┘  └──────┬───────┘  └────────┬─────────┘
     │               │                   │
     ▼               ▼                   ▼
┌─────────────────────────────────────────────────────────────────┐
│                     Main.kt (Orquestrador)                       │
│  executePrompt() — roteamento, rate limiting, provider selection │
│  handleConfirmButton() / handleCancelButton()                    │
│  buildLlmPrompt() — injeção de contexto da sessão               │
└──────┬──────────────────────┬───────────────────────────────────┘
       │                      │
       ▼                      ▼
┌──────────────────┐  ┌──────────────────┐
│ DiscordPromptAgent│  │ GroqPromptAgent  │
│  (Google ADK +   │  │  (Groq API via   │
│   Gemini)        │  │  raw HTTP)       │
└──────┬───────────┘  └──────┬───────────┘
       │                     │
       └──────────┬──────────┘
                  ▼
┌─────────────────────────────────────────────────────────────────┐
│                    DiscordServerTools                            │
│  @Tool-annotated methods: criar/editar/excluir canais,          │
│  cargos, categorias, banir membros, reordenar cargos            │
└──────┬──────────────────────────────────────────────────────────┘
       ▼
┌─────────────────────────────────────────────────────────────────┐
│                   DiscordAdminService                           │
│  Chamadas reais à API JDA, verificação de permissões,           │
│  validação pós-execução (PostExecutionChecker)                  │
└──────┬──────────────────────────────────────────────────────────┘
       ▼
┌─────────────────────────────────────────────────────────────────┐
│              Confirmation Stores (Pending Actions)              │
│  PendingDeleteStore / PendingRoleReorderStore                   │
│  TTL-based in-memory stores, 5-minute expiry                    │
└─────────────────────────────────────────────────────────────────┘
```

## Stack Tecnológico

| Componente | Tecnologia |
|---|---|
| **Linguagem** | Kotlin (JVM 25) |
| **Build** | Gradle 9.1.0 + Kotlin DSL |
| **Framework Discord** | JDA 6.4.1 + jda-ktx 0.14.2 |
| **IA Primária** | Google ADK 0.2.0 (Gemini) |
| **IA Fallback** | Groq API (HTTP direto via `HttpURLConnection`) |
| **JSON Parsing** | BSON 4.10.2 (`org.bson.Document`) |
| **Config** | dotenv-kotlin 6.5.1 |
| **Corrotinas** | kotlinx-coroutines-reactor 1.8.1 |

## Componentes Principais

### 1. Orquestrador (`Main.kt`)

Ponto de entrada. Inicializa JDA, registra slash commands (`/prompt`, `/sessao iniciar|encerrar`), e gerencia três fluxos de eventos:

- **Slash commands** — `/prompt <pedido>` executa um prompt administrativo; `/sessao iniciar` cria canal privado
- **Mensagens em canal de sessão** — processa pedidos do admin dentro do canal privado com contexto acumulado
- **Button interactions** — confirma/cancela ações destrutivas pendentes

### 2. Camada de Agentes (`agent/`)

| Arquivo | Propósito |
|---|---|
| `DiscordPromptAgent.kt` | Agente primário. Usa Google ADK com Gemini. Injeção de contexto por heurística de keywords. Retry em quota exceeded. |
| `GroqPromptAgent.kt` | Agente fallback. HTTP POST raw para Groq API (OpenAI-compatible). Round-robin em múltiplas API keys. |
| `PromptAgentResult.kt` | Data class com `message`, `pendingDeleteAction?`, `pendingRoleReorderAction?`, `cacheable`, `toolCalls` |
| `StoredToolCall.kt` | Data class para log/auditoria: `toolName`, `params` |

**Tool definitions:** `DiscordServerTools.kt` contém todos os métodos `@Tool`-anotados que o agente pode chamar. Cada método retorna `Map<String, String>` com chave `status` (`success`/`error`/`confirmation_required`).

### 3. Camada de Integração Discord (`discord/`)

| Arquivo | Propósito |
|---|---|
| `DiscordAdminService.kt` | Executa comandos via JDA, valida permissões do ator e do bot |
| `DiscordCommand.kt` | Sealed interface com data classes para cada operação (CreateTextChannel, EditRoleColor, BanMember, etc.) |
| `PostExecutionChecker.kt` | Verificação pós-execução — detecta falhas silenciosas da API Discord |
| `ResponseRenderer.kt` | Extension functions para renderizar `PromptAgentResult` no Discord |

### 4. Sistema de Confirmação (`discord/confirmation/`)

Ações destrutivas (deletes, reorders) seguem um padrão de duas fases:

1. **Stage:** A tool cria uma `PendingAction` no store e retorna `confirmation_required` + `confirmationId`
2. **Commit:** O usuário clica "Sim, excluir" / "Sim, reorganizar" → o bot executa a ação real

| Arquivo | Propósito |
|---|---|
| `PendingAction.kt` | Interface + `PendingActionStore<T>` genérico com TTL (5 min) |
| `PendingDeleteAction.kt` | Data class para ações de exclusão (channel/category/role) |
| `PendingDeleteStore.kt` | Store especializado para deletes, validação de targets |
| `PendingRoleReorderAction.kt` | Data class para reordenamento de cargos |
| `PendingRoleReorderStore.kt` | Store especializado para reordenamento |

### 5. Gestão de Sessões (`discord/session/`)

Cria canais privados (permission-locked) para conversas multi-etapas com contexto acumulado.

| Arquivo | Propósito |
|---|---|
| `PromptSession.kt` | Data class: guildId, channelId, actorId |
| `PromptSessionStore.kt` | Dual-index store (por canal, por guild+actor) com buffer circular de 12 mensagens |
| `SessionManager.kt` | Cria/remove canais de sessão com permissões restritas |

### 6. Rate Limiting (`ratelimit/`)

`AdaptiveRateLimiter.kt` — Three-tier limiter:
- **Sliding window RPM** (default 13) — throttles quando janela cheia
- **Daily cap** (default 900) — bloqueia quando cota diária excedida
- **Escalating cooldown** — 30s → 60s → 180s → 300s em 429s consecutivos

### 7. Utilitários (`util/`)

| Arquivo | Propósito |
|---|---|
| `ColorResolver.kt` | Mapeamento bilíngue de nomes de cores → hex `#RRGGBB` |
| `Extensions.kt` | `String.containsAny()` e `String.splitNames()` |
| `ResultMapping.kt` | `Map<String,String>.toPromptResult()` e `.resultText()` |

### 8. Configuração (`config/`)

`Env.kt` — Singleton que lê de `System.getenv()` (prioridade) e `.env` (fallback via java-dotenv).

## Fluxo de uma Requisição Típica

```
1. Usuário: /prompt pedido:crie um canal de texto chamado geral
2. JDA event → Main.kt slash command listener
3. Permission check (ADMINISTRATOR ou dono)
4. executePrompt():
   a. resolveProvider() → GEMINI ou GROQ
   b. AdaptiveRateLimiter.acquire() → Allowed/Throttled/Cooldown/DailyCapExhausted
   c. Se throttled/cooldown/daily cap → fallback para Groq
   d. DiscordPromptAgent.run() ou GroqPromptAgent.run()
5. Agente constrói contexto (keyword heuristic: "canal" → injeta lista de canais)
6. Prompt enviado ao LLM com tool definitions
7. LLM retorna tool calls (ex: createTextChannel)
8. DiscordServerTools.createTextChannel() → DiscordAdminService.createTextChannel()
9. PostExecutionChecker.verify() → null (ok) ou warning string
10. Resultado renderizado via ResponseRenderer.sendPromptResult()
11. Se ação destrutiva: botões Yes/No → usuário confirma → executa
```

## Variáveis de Ambiente

Ver `.env.example` para a lista completa. Principais:

| Variável | Obrigatória | Propósito |
|---|---|---|
| `DISCORD_TOKEN` | Sim | Token do bot Discord |
| `GOOGLE_API_KEY` | Para Gemini | API key do Google AI |
| `GROQ_API_KEY` ou `GROQ_API_KEYS` | Para fallback | API key(s) do Groq |
| `LLM_PROVIDER` | Não | `GEMINI` ou `GROQ` (força provedor) |
| `MONGO_URI` / `MONGO_DB` | Não | Persistência MongoDB (opcional) |
