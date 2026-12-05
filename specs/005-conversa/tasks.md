# Tasks — Fatia 5, conversa (spec 005)

`[ ]` pendente, `[~]` em andamento, `[x]` concluída (com o hash do commit),
`[-]` cancelada. Task com critério A fecha quando o teste passa no
`./gradlew build`; task com critério D fecha quando o roteiro manual é
executado e confirmado.

## T0 — MongoDB

Fim do bloco: o MongoDB sobe no compose e nos testes, e aparece no health.

- [x] T001 (3663126) `mongo:8.0.38` no `docker-compose.yml` (cache de 256 MB,
  `mem_limit`, healthcheck, volume), `spring-boot-starter-data-mongodb`,
  `testcontainers-mongodb` com `@ServiceConnection`,
  `spring.mongodb.*` e a representação `standard` do UUID,
  `MONGODB_*` no `.env.example`. `mongo` no `/actuator/health` (sem
  detalhes). Memória do compose parado medida. ADR 0012.

## T1 — Dados

Fim do bloco: a conversa grava, acrescenta pares e expira.

- [x] T101 (38b306b) `Conversation` e `ConversationMessage`; `ConversationRepository`
  com o `MongoTemplate` (criação, leitura, listagem por dono sem as
  mensagens, append do par com `$push`/`$each`, `$inc` e `$set`, janela
  com `$slice`; sempre filtrando por dono); `ConversationProperties`;
  `ConversationIndexes` (índice da listagem e TTL, com `collMod` quando o
  prazo muda). Domínio `conversation` no `ArchitectureTest` e no
  `docs/sdd.md`; regras novas (MongoDB só em `conversation.repository` e
  `.config`; `chat` sem `conversation`). Testes do repositório, A8.

## T2 — Conversa

Fim do bloco: a pessoa conversa, com o histórico na resposta (ainda sem
reescrita).

- [x] T201 (a896512) `ConversationService` (criar, ler, listar),
  `ConversationController` (`POST` e `GET /v1/conversations`, `GET
  /{id}`), `ConversationNotFoundException` (`404`, também pra alheia),
  `conversationId` no MDC e no padrão do log. A6, A9.
- [x] T202 (84a1c42) `POST /v1/conversations/{id}/questions`: `HistoryMessage`,
  `AnswerRequest`, `QuestionAnsweringService.answer(AnswerRequest,
  caller)` (a pergunta avulsa vira um caso dele), histórico no
  `PromptBuilder` e nos prompts (`answer-user.st`, regra 6 no
  `answer-system.st`), par gravado inclusive no "não encontrei". A2, A4,
  A7.

## T3 — Reescrita

Fim do bloco: a pergunta de continuação busca pela pergunta reescrita.

- [x] T301 (8ddb7ce) `QuestionRewriter` e os prompts `rewrite-system.st` e
  `rewrite-user.st`; reescrita só com histórico; fake devolve a pergunta
  como veio; `UnreadableRewriteException` (`502`); `rewrittenQuestion` na
  resposta e na conversa; passo da reescrita no log (tempo, tokens,
  tamanho). A1, A3, A5.

## T4 — Demo e fechamento

Fim do bloco: D1 a D3 confirmadas, versão 0.5.0.

- [x] T401 (09e6049) Parte 7 do `docs/demo.http`; README (MongoDB na stack e no
  "Como rodar", endpoints da conversa, exemplo).
- [x] T402 (2c663d9) **D1 a D3:** trample e, na mesma conversa, "e se ela também
  tiver first strike?"; a mesma pergunta avulsa; outra pessoa lendo a
  conversa.
  *Rodada pelo Claude em 05/12/2026 ~03h40 (Groq, `openai/gpt-oss-120b`,
  regras completas), esperando a confirmação do Andrews.* Conversa criada
  (`201`, sem LLM). "como funciona trample?" → resposta citando a 702.19
  (p. 152–153), `rewrittenQuestion` nula. **D1:** "e se ela também tiver
  first strike?" → reescrita "E se a criatura com trample também tiver
  first strike?" (533 ms, 423 tokens de entrada), resposta falando das
  duas, citando a 702.19 (p. 152) e a **702.4** (double strike, p. 147,
  que descreve a etapa de first strike), **não a 702.7** que a spec
  espera: a 702.7 (trecho 296) ficou fora do top-5 da reescrita (os três
  trechos de trample e o de double strike na frente); avulsa, ela veio
  com 0,704. A última frase da resposta ("não atribui dano ao defensor
  até a segunda etapa") parece ir além dos trechos: avaliação da fatia 7.
  **D2:** a mesma pergunta avulsa → resposta sobre first strike e double
  strike, sem trample (entendeu "ela" como outra criatura). **D3:** `edu`
  lendo a conversa → `404` "Conversa não encontrada". Conversa com 4
  mensagens, a reescrita na terceira, as fontes nas respostas; listagem
  com `messageCount` 4. Log com `[demo] [conversationId]` nas três linhas
  (criação, reescrita, resposta), sem o texto da reescrita; nenhum WARN
  ou ERROR.
  **Confirmado pelo Andrews em 05/12/2026: "confirmado, pode afrouxar a
  D1".** A D1 passou a esperar a regra de trample e uma regra da etapa de
  first strike (spec 0.5.2), sem exigir a 702.7.
- [x] T403 (20cf959) Revisão de coerência (spec, plan, tasks, roadmap, arquitetura,
  `docs/sdd.md`, README, CHANGELOG), `VERSION` 0.5.0, spec `congelada`
  com `implementacao: "0.5.0"`. Tag `v0.5.0`.
