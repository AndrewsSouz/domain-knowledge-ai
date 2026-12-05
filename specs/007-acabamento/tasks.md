# Tasks — Fatia 7, acabamento (spec 007)

`[ ]` pendente, `[~]` em andamento, `[x]` concluída (as do bloco T0 com o
hash do commit), `[-]` cancelada. Task com critério A fecha quando o teste
passa no `./gradlew build`; task com critério D fecha quando o roteiro
manual é executado e confirmado.

## T0 — Revisão (0.7.0)

Fim do bloco: todos os achados com decisão, bug e risco corrigidos, regras
novas no `ArchitectureTest`, versão 0.7.0.

- [x] T001 (f99702f) Revisão de todo o código (produção e testes) pelo
  `docs/boas-praticas.md`, com o levantamento por script dos sinais da §2;
  achados em `specs/007-acabamento/revisao.md` (plan §3). Sem código.
- [x] T002 (72814c4) Decisão dos achados de clareza (os 12 aprovados); as correções
  viram as tasks T003 a T011, uma por domínio (ou por achado grande).
- [x] T003 (ec36e3b) **R18 (bug):** `ShutdownAwareSleeperTest` espera a thread
  dormindo (`TIMED_WAITING`) antes do desligamento, sem `Thread.sleep`. A1.
- [x] T004 (8a91c31) **R14 (risco):** falha do ciclo do `OutboxPublisher` com o banco
  fora vira `WARN` uma vez, no máximo um por minuto depois, e a volta é
  avisada; listener do domínio que falha continua `ERROR`. Comentário do
  `catch` (R22). A1.
- [x] T005 (0eee906) **R01, R13:** `Sleeper` e `ShutdownAwareSleeper` pra
  `shared.service`, `PortableOutputConverter` pra
  `infrastructure.ai.integration`. Regras do `util` (`final`, construtor
  privado, só estáticos) e de nome (`*Utils`, `*Helper`). A2.
- [x] T006 (b66fe22) **R12:** `shared.util.Causes.chain` no lugar dos seis laços pela
  cadeia de causas.
- [x] T007 (c8eaaeb) **R03, R04, R21, R22:** `ingestion` e `document`: `!= FAILED` no
  lugar do conjunto, comentário impessoal, nulo vira vazio nos records
  (`Caller`, `UploadRequest`, `NewDocument`), comentários desatualizados.
- [x] T008 (9803c3d) **R06:** `DocumentIndexer` vira uma classe só (sem o
  `EmbeddingIndexer`).
- [x] T009 (e695b35) **R09:** `chat.util.TokenUsage.describe` no lugar do estático
  do `QuestionAnsweringService`; `PromptBuilder.history` documentado pro
  uso da reescrita.
- [x] T010 (4480dc2) **R15, R16:** `errorBody` devolve `Optional`; `DurationFormat`
  com horas e dias no log do `OutboxCleaner`.
- [x] T011 (f127a58) **R19:** critério da spec no javadoc dos testes da tabela.
  Regras dos testes (sem `@MockitoBean` em `@IntegrationTest`, sem
  `Thread.sleep`, com a exceção do R20). A2.
- [x] T012 (1b3d55a) Regras de produção que já passam: injeção por campo,
  `@Transactional` fora de controller, `System.out`/`printStackTrace`/JUL.
  A2.
- [x] T013 (ed98d34) Revisão de coerência (spec, plan, tasks, roadmap, `docs/sdd.md`,
  `docs/boas-praticas.md`, CHANGELOG), `VERSION` 0.7.0. Tag `v0.7.0`. A1.

## T1 — Observabilidade (0.8.0)

Fim do bloco: métricas no `/actuator/prometheus`, um trace do upload ao
`INDEXED`, painel e Jaeger no perfil `observability`, versão 0.8.0.

- [x] T101 Dependências (`spring-boot-starter-opentelemetry`,
  `micrometer-registry-prometheus`), exposição do `prometheus`,
  amostragem, exportação OTLP desligada por padrão, observação do Kafka
  ligada, tracing e métricas no `@IntegrationTest`, trace id no log. A7,
  RNF3, RNF6.
- [x] T102 Trace pelo outbox: `V6__outbox_trace_parent.sql`, `Outbox`
  grava o `traceparent`, `OutboxPublisher` publica no span filho; ADR
  0014 aceito. A5.
- [x] T103 Métricas e observações da indexação (`dka.indexing.*`, espera
  do limitador), `dka.documents` e os gauges do outbox. A3 (parte), A4.
- [ ] T104 Métricas e observações da pergunta e da conversa
  (`dka.question.*`, `dka.questions`, `dka.llm.provider.refusals`). A3,
  A4, A6.
- [ ] T105 Perfil `observability` do compose (Prometheus, Grafana com o
  painel, Jaeger), `.env.example`, README e `docs/demo.http`.
- [ ] T106 **D1:** painel e traces com o recorte 702; memória do perfil.
- [ ] T107 Revisão de coerência (spec, plan, tasks, roadmap, arquitetura,
  README, CHANGELOG), `VERSION` 0.8.0. Tag `v0.8.0`.

## T2 — Avaliação (0.9.0)

Fim do bloco: `./gradlew evaluate` roda contra a aplicação e gera o
relatório; linha de base em `docs/avaliacao.md`, versão 0.9.0.

- [ ] T201 Source set `evaluation`, `EvaluationSet` com o conjunto em
  YAML, `RuleMatcher` (conferido contra trechos reais), `EvaluationMetrics`.
  A8, A9.
- [ ] T202 `EvaluationClient` (espera no `503`), `EvaluationReport`,
  `EvaluationRunner` e a task `evaluate`.
- [ ] T203 **D2:** avaliação nas regras completas, análise dos erros em
  `docs/avaliacao.md`.
- [ ] T204 Revisão de coerência, `VERSION` 0.9.0. Tag `v0.9.0`.

## T3 — Segurança, qualidade e 1.0.0

Fim do bloco: CI verde com Dependency-Check e Sonar, README final, versão
1.0.0.

- [ ] T301 JaCoCo e `.github/workflows/ci.yml` com o job `build`. A10.
- [ ] T302 Dependency-Check (plugin, job, cache, supressões); correção ou
  supressão das vulnerabilidades altas. A11. *Depende da chave do NVD.*
- [ ] T303 Sonar (plugin, job); achados da primeira análise no
  `revisao.md` e corrigidos como na revisão. A12. *Depende da conta e do
  token do SonarCloud.*
- [ ] T304 README final (RF17) com os badges. **D3:** README seguido do
  zero num clone limpo.
- [ ] T305 Revisão de coerência final (todas as specs `congelada`,
  roadmap, arquitetura, CHANGELOG), `VERSION` 1.0.0. Tag `v1.0.0`.
