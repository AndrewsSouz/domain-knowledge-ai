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
- [ ] T204 Integração ponta a ponta (A1, A2, A3).

## T3 — Demo e fechamento

Fim do bloco: D1 a D3 confirmadas, versão 0.3.0.

- [ ] T301 `docs/demo.http` (parte 5, perguntas) e uma chamada real de
  fumaça com o `gemini-3.8-flash`: saída estruturada, língua da resposta,
  tokens no log. Gasta 1 da cota.
- [ ] T302 **D1:** perguntas em português sobre o recorte 702 → resposta
  correta, em português, citando 702.19 e 702.2 com página.
- [ ] T303 **D2:** calibragem do limiar com perguntas sem relação e do
  mesmo assunto sem resposta; scores anotados no plan §12.
- [ ] T304 **D3:** GIF da pergunta e da resposta no README.
- [ ] T305 Revisão de coerência (spec, plan, tasks, roadmap, arquitetura,
  `docs/sdd.md`, README, CHANGELOG), ADR 0009 `aceito`, `VERSION` 0.3.0,
  spec `congelada` com `implementacao: "0.3.0"`. Tag `v0.3.0`.
