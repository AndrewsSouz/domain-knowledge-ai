# Tasks — Fatia 4, permissão na recuperação (spec 004)

`[ ]` pendente, `[~]` em andamento, `[x]` concluída (com o hash do commit),
`[-]` cancelada. Task com critério A fecha quando o teste passa no
`./gradlew build`; task com critério D fecha quando o roteiro manual é
executado e confirmado.

## T0 — Identidade

Fim do bloco: toda requisição a `/v1` precisa dos cabeçalhos do gateway, e
os testes que já existem passam com uma identidade padrão.

- [x] T001 (d279cc1) `spring-boot-starter-security`; `SecurityConfiguration` (filtro
  de cabeçalho com `exceptionIfHeaderMissing = false`, `/actuator/**` e
  `/error` abertos, sem sessão nem CSRF), `GatewayProperties`,
  `GatewayGroupsDetailsSource` e `GroupNames` (normalização),
  `GatewayAuthenticationEntryPoint` (`401` em Problem Details). Identidade
  padrão nos testes (`ApiClient`, `WebMvcGatewayIdentity`). Conferir: o
  Boot não gera usuário com senha, e o MockMvc aplica a cadeia sem
  `spring-boot-starter-security-test`. Papel `security` na tabela do
  `docs/sdd.md` e no `ArchitectureTest`; regra: Spring Security só em
  `shared.security` e `shared.config`. A1, A7 (normalização).
  *A leitura dos grupos veio da T002: a cadeia não monta a autenticação
  sem ela.*
- [x] T002 (b3e4d29) `Caller`, `CallerArgumentResolver`; `LogContext` de
  `shared.util` pra `shared.observability` (papel novo na tabela e no
  `ArchitectureTest`); `UserLogContextFilter` (pela `getUserPrincipal()`,
  depois da cadeia do Spring Security) e `[user]` no padrão do log. A8.

## T1 — Dados

Fim do bloco: documento com dono e grupos no banco e na resposta; os
anteriores no grupo `todos`.

- [x] T101 (91b2f05) `V3__document_groups.sql`; `Document` com `groups`
  (`List<String>` ↔ `text[]`, conferir o mapeamento do Hibernate) e
  `isReadableBy`; `DocumentResponse` com `uploadedBy` e `groups`;
  `SHA256_UNIQUE_CONSTRAINT` novo. A7 (`isReadableBy`), teste da
  migration.

## T2 — Envio

Fim do bloco: upload com grupos, `403` pra grupo alheio, duplicado por
dono.

- [x] T201 (a826cd3) `groups` no `DocumentUploadController` (repetido e com
  vírgulas), validação, `GroupNotAllowedException` (`403`), dono no
  `NewDocument`, duplicado por `(sha256, dono)`. A2, A6.

## T3 — Leitura

Fim do bloco: listagem, `GET` e trechos mostram só o que a pessoa lê.

- [x] T301 (6dbf847) `DocumentQueryService.getReadable` e listagem com o filtro (SQL
  nativo paginado); `ChunkQueryService.findByDocument` pelo `getReadable`;
  documento alheio → `404`. A3.

## T4 — Busca

Fim do bloco: busca e pergunta só com trechos permitidos, com o top-k
cheio mesmo usando o índice HNSW.

- [x] T401 (15e5770) `ChunkRepository.findSimilar` com o filtro de leitura e `set
  local hnsw.iterative_scan = strict_order` (conferir o `String[]` como
  `text[]` no `JdbcClient`). A5, com o `EXPLAIN` e o controle sem a busca
  iterativa. *O `Caller` no `RetrievalService` (`search`, `findRelevant`),
  no `QuestionAnsweringService` e nos dois controllers veio pra cá: com o
  repositório pedindo a pessoa, sem isso não compila.*
- [x] T402 (13dbf86) A4 pelo HTTP: busca e pergunta com trecho alheio idêntico à
  pergunta, que não aparece nos resultados nem no prompt; testes dos
  controllers com a pessoa dos cabeçalhos.

## T5 — Demo e fechamento

Fim do bloco: D1 e D2 confirmadas, versão 0.4.0.

- [ ] T501 PDF dos organizadores gerado por script (fixture), parte 6 do
  `docs/demo.http`, README (cabeçalhos, `groups`, requisito do gateway).
- [ ] T502 **D1 e D2:** o documento só pra `organizadores`; a mesma
  pergunta por quem está e por quem não está no grupo; "como funciona
  trample?" por quem está em `todos`.
- [ ] T503 Revisão de coerência (spec, plan, tasks, roadmap, arquitetura,
  `docs/sdd.md`, README, CHANGELOG), `VERSION` 0.4.0, spec `congelada` com
  `implementacao: "0.4.0"`. Tag `v0.4.0`.
