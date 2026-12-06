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
- [x] T104 Métricas e observações da pergunta e da conversa
  (`dka.question.*`, `dka.questions`, `dka.llm.provider.refusals`). A3,
  A4, A6.
- [x] T105 Perfil `observability` do compose (Prometheus, Grafana com o
  painel, Jaeger), `.env.example`, README e `docs/demo.http`.
- [x] T106 **D1:** painel e traces com o recorte 702; memória do perfil.
  *Rodada em 05/12/2026 ~20h–21h10 (Gemini no embedding, Groq no LLM,
  parte 9 do `docs/demo.http`).* **Primeira rodada**, dois problemas
  corrigidos: (1) 44 dos 50 traces eram a leitura do `/actuator/prometheus`
  a cada 15 s, cada uma com 3 spans do Spring Security; o `/actuator` e os
  filtros do Spring Security deixaram de ser observados; (2) o p50/p95 da
  indexação ficou vazio: o timer nasce na primeira indexação, o Prometheus
  já o lê valendo 1, e o `rate()` não vê o aumento. A aplicação passou a
  expor o `_created` de cada série (OpenMetrics) e o Prometheus põe um zero
  nesse instante (`created-timestamp-zero-ingestion`); junto, os exemplars
  ligando os gráficos de duração ao trace no Jaeger. **Segunda rodada:**
  p50/p95 da indexação ~3,5 s já no primeiro upload; documentos por status,
  perguntas por resultado, duração por etapa, tokens e recusas no painel;
  no Jaeger, só as requisições da API, o trace do upload até o fim da
  indexação e o da continuação com histórico, reescrita, embedding, busca
  e LLM. Recusas `rate.limit` do Groq (limite por minuto, ~15 mil tokens
  por minuto no painel): traces de 20 spans com o `429` e a segunda
  tentativa respondida; de 17 spans com o `503`. A continuação "e se ela
  também tiver first strike?" ficou sem resposta com o recorte indexado
  junto das regras completas (cada parágrafo de trample duas vezes no
  top-5; item novo no backlog) e foi respondida, citando a 702.19 e a
  702.4, só com as regras completas. Memória do perfil com dados: Grafana
  ~159 MB, Prometheus ~60 MB, Jaeger ~22 MB (~240 MB; meta do RNF2, ~300
  MB). **Confirmadas em 05/12/2026.**
- [x] T107 Revisão de coerência (spec, plan, tasks, roadmap, arquitetura,
  README, CHANGELOG), `VERSION` 0.8.0. Tag `v0.8.0`.

## T2 — Avaliação (0.9.0)

Fim do bloco: `./gradlew evaluate` roda contra a aplicação e gera o
relatório; linha de base em `docs/avaliacao.md`, versão 0.9.0.

- [x] T201 Source set `evaluation`, `EvaluationSet` com o conjunto em
  YAML, `RuleMatcher` (conferido contra trechos reais), `EvaluationMetrics`.
  A8, A9.
- [x] T202 `EvaluationClient` (espera no `503`), `EvaluationReport`,
  `EvaluationRunner` e a task `evaluate`.
- [x] T203 **D2:** avaliação nas regras completas, análise dos erros em
  `docs/avaliacao.md`.
  *Rodada em 05/12/2026 ~22h19 (Groq `gpt-oss-120b` no LLM, Gemini no
  embedding, regras completas no grupo `todos`).* Recall@5 95%, MRR 0,74,
  citou a regra em 18 de 20, nenhum falso negativo nem falso positivo.
  Dois erros: gabarito incompleto no deathtouch (704.5h repete a 702.2b) e,
  na continuação do first strike, uma frase que contradiz a fonte citada,
  achada lendo a resposta (a medida não pega). **Confirmadas em
  05/12/2026.**
- [x] T204 Correção do gabarito (as regras de mesmo texto contam todas,
  achado da D2). Revisão de coerência, `VERSION` 0.9.0. Tag `v0.9.0`.

## T3 — Segurança, qualidade e 1.0.0

Fim do bloco: CI verde com Dependency-Check e Sonar, README final, versão
1.0.0.

- [x] T301 JaCoCo e `.github/workflows/ci.yml` com o job `build`. A10.
  *CI verde no primeiro push (05/12/2026, 4 min 8 s); cobertura de 93% das
  linhas.*
- [x] T302 Dependency-Check (plugin, job, cache, supressões); correção ou
  supressão das vulnerabilidades altas. A11. *Depende da chave do NVD.*
  Primeira análise (331 dependências): quatro acima de 7. O driver do
  MongoDB sobe de 5.8.1 pra 5.11.1 (CVE-2026-18710, -88032, -88033); o
  CVE-2026-53914 do Kotlin é falso positivo (cache de build do compilador;
  no jar só o runtime) e fica suprimido. Sobram 20 médias e baixas
  (OpenTelemetry, kafka-clients). *Job verde no CI (06/12/2026).*
- [x] T303 Sonar (plugin, job); achados da primeira análise no
  `revisao.md` e corrigidos como na revisão. A12. *Depende da conta e do
  token do SonarCloud.* Primeira análise pelo build (05/12/2026): 91,4% de
  cobertura, quality gate passando. Achados S01 a S09: S01 (regex
  quadrática no texto enviado, risco) corrigido; S07 a S09 falsos
  positivos; S05 e S06 (clareza) aprovados e corrigidos. *Quality gate
  passando no CI (06/12/2026).*
- [x] T304 README final (RF17) com os badges. **D3:** README seguido do
  zero num clone limpo. README reescrito pra quem chega (problema,
  decisões com os ADRs, números, limitações, badges); o Dependency-Check
  num workflow próprio, pro badge dele. *Rodada em 06/12/2026 ~0h30 (clone
  limpo, volumes vazios, provedores fake: compose, `bootRun`, upload das
  regras e do recorte até `INDEXED`, busca e pergunta).* O comando do
  recorte passa a usar uma pasta própria no `/tmp`, e o tempo da indexação
  com o embedding fake ficou documentado. **Confirmadas em 06/12/2026.**
- [x] T305 Revisão de coerência final (todas as specs `congelada`,
  roadmap, arquitetura, CHANGELOG), `VERSION` 1.0.0. Tag `v1.0.0`.
