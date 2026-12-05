# Tasks — Fatia 3, consulta RAG (spec 003)

`[ ]` pendente, `[~]` em andamento, `[x]` concluída (com o hash do commit),
`[-]` cancelada. Task com critério A fecha quando o teste passa no
`./gradlew build`; task com critério D fecha quando o roteiro manual é
executado e confirmado.

## T0 — Preparação

Fim do bloco: Spring AI no build, aplicação sobe com o LLM fake, regras de
arquitetura no build.

- [x] T001 (be329df) `spring-ai-bom` 2.0.3 por `mavenBom`, starter do Google GenAI,
  Spring Boot 4.1.3, propriedades do plan §9 (`ChatProperties`,
  `QuestionProperties`), `AI_CHAT_PROVIDER` comentada no `.env.example`,
  `spring.ai.model.chat=none` forçado nos testes. `FakeChatModel` e
  `ChatConfiguration` (fake com aviso quando o provedor é `none`). Conferir
  os nomes das propriedades do starter e que `spring.ai.retry.max-attempts:
  0` é aceito. A7.
- [x] T002 (b027f85) ArchUnit 1.5.1: regra do provedor (A8) e as regras do
  `docs/sdd.md` que o código já cumpre (plan §10).

## T1 — Fronteira do LLM

Fim do bloco: todo erro do provedor sai traduzido, com no máximo uma
repetição, e o SDK do Google não repete sozinho.

- [x] T101 (74e5405) Exceções `Chat*`, `ChatErrorTranslator`, tradutores Gemini e
  genérico, `GeminiQuotaDetails` (hoje `GeminiErrorReader`) extraído do adaptador de embedding (os
  testes da fatia 2 continuam verdes). A6 (Gemini).
- [x] T102 (e83f58b) `ProviderErrorAdvisor` com o `Sleeper` (A6, repetição).
- [x] T103 (bb8385f) `GeminiChatConfiguration`: `Client` sem retry e com timeout;
  teste com servidor HTTP local (A6, sem retry do SDK).

## T2 — Consulta

Fim do bloco: `POST /v1/questions` responde ponta a ponta com o fake.

- [x] T201 (30cafb0) `PromptBuilder`, `answer-system.st` e `answer-user.st` (RF5).
- [x] T202 (d121583) `QuestionAnsweringService`: limiar, chamada, citações, log
  (A5).
- [x] T203 (106a3a5) `QuestionController` e handler dos erros do LLM (A4, A6 HTTP).
- [x] T204 (4b62165) Integração ponta a ponta (A1, A2, A3).

## T3 — Demo e fechamento

Fim do bloco: o Groq respondendo de verdade, D1 e D2 confirmadas, versão
0.3.0.

- [x] T301 (156e887) `docs/demo.http` (parte 5, perguntas) e uma chamada real de
  fumaça: saída estruturada, língua da resposta, tokens no log.
  *Em 04/12 (~20h30), o Gemini estava em pico: um `503` "high demand" e
  três timeouts de 30 s, ~5 da cota do dia gastas; uma chamada direta com
  7 tokens levou 28 s. Daí os commits `d46f1e5` (log do erro com o
  motivo) e `b471cb7` (`thinking-level: low`; teste de que o schema vai
  nativo, como `responseJsonSchema`), e a T302.*
  *Fumaça no Groq em 04/12 (~21h40): a primeira pergunta voltou `503`,
  com o `400` "invalid JSON schema" do Groq no log (`format: int32` nas
  citações); corrigido no `e6735b7`. Depois, saída estruturada certa,
  tokens no log (~2.450 de entrada, ~250 de saída).*
- [x] T302 (5674dc2) Groq como segundo provedor (spec 0.3.2, plan §6.5): starter da
  OpenAI, propriedades do §9, `OpenAiChatConfiguration` (chave
  obrigatória), `OpenAiChatErrorTranslator`, `com.openai` na regra do A8.
  A6 (Groq, OpenAI SDK), A7.
- [x] T303 (156e887) **D1:** perguntas em português sobre as regras completas →
  resposta correta, em português, citando 702.19 e 702.2 com página; em
  inglês → inglês. No Groq (spec 0.3.3: o Gemini fica sem rodada).
  *Rodada em 04/12 (~21h40–21h50), plan §12: 702.19b (p. 152–153), 702.2
  (p. 146–147) e 704.5h, 702.7 em inglês; "como funciona trample?" saiu em
  espanhol até o `d3436f6`. Confirmada pelo Andrews em 04/12.*
- [x] T304 (09ae665) **D2:** limiar em 0,65, a partir da calibragem do plan §12
  (relacionadas 0,68–0,84; mesmo assunto sem resposta 0,59–0,64; sem
  relação 0,49–0,51). Sem relação e mesmo assunto → "não encontrei", sem
  chamar o LLM.
  *Rodada em 04/12 (~21h20) com o limiar em 0,65, pela `/v1/questions`
  com o LLM fake: as quatro do mesmo assunto (melhor score 0,59–0,64) e as
  sem relação (0,49) → "não encontrei", "LLM não chamado" no log;
  relacionadas passam (trample 5/5 trechos, first strike 2/5). Confirmada
  pelo Andrews em 04/12.*
- [-] T305 **D3:** GIF da pergunta e da resposta no README, gravado no
  terminal. *Cancelada na spec 0.3.3: fora do escopo da fatia.*
- [x] T306 (36ed1fb) Revisão de coerência (spec, plan, tasks, roadmap, arquitetura,
  `docs/sdd.md`, README, CHANGELOG), `VERSION` 0.3.0, spec `congelada` com
  `implementacao: "0.3.0"`. Tag `v0.3.0`.
