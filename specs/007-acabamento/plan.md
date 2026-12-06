# Plano técnico — Fatia 7, acabamento (spec 007)

Derivado da spec 007 v0.7.0. Aqui fica o "como"; o "por quê" do trace
atravessando o outbox está no ADR 0014. Nomes de código em inglês.

A fatia tem quatro blocos, e cada um fecha numa versão. Os blocos 2 a 4
são detalhados aqui no que já dá pra decidir; o que depende do resultado
do bloco anterior (os achados da revisão, a primeira análise do Sonar) vira
task quando aparece.

## 1. Respostas ao §7 da spec

1. **`revisao.md`:** uma seção por domínio (na ordem dos pacotes:
   `shared`, `document`, `ingestion`, `indexing`, `retrieval`, `chat`,
   `conversation`, `infrastructure/*`, testes), e dentro dela uma lista
   com id (`R01`, `R02`...). Cada achado: severidade, seção da página,
   arquivo e linha, o problema em uma ou duas frases, a correção proposta
   e uma linha **Decisão** (bug e risco já nascem "corrigir"; clareza fica
   em aberto até a decisão; gosto, "anotado"). Detalhe no §3.
2. **Regras novas do `ArchitectureTest`:** as que a página afirma e o
   ArchUnit lê no bytecode, sem falso positivo. Lista no §4.
3. **Métricas:** prefixo `dka.`, nomes e etiquetas no §6.2. Documentos por
   status por consulta periódica ao banco (a cada 30 s): contador nas
   transições perderia o que já existe e erraria a cada queda. Tokens e
   duração da chamada ao LLM já vêm das observações do Spring AI
   (`gen_ai.client.token.usage`, `gen_ai.client.operation`).
4. **`/actuator/prometheus`** na mesma porta e aberto, como o health (ADR
   0011): o gateway só encaminha `/v1/**`, e a aplicação só é alcançada
   por ele (requisito de implantação já escrito no ADR 0011). A porta
   própria de gerenciamento seria a defesa em profundidade, mas muda a
   URL do health pra quem já usa e pede mais uma porta aleatória em cada
   teste de integração; fica registrada como alternativa no §6.6.
5. **Spans do banco:** só as etapas do domínio. Spans de cada consulta
   JDBC pedem uma dependência a mais (`datasource-micrometer`) e enchem o
   trace de linhas curtas que não respondem nenhuma pergunta da spec; o
   tempo do banco já aparece dentro dos spans do domínio (busca, gravação
   dos trechos). O MongoDB tem observação pronta no driver e entra de
   graça, se o Boot ligar sozinho; não se escreve código pra isso.
6. **Compose:** `prom/prometheus`, `grafana/grafana` e
   `jaegertracing/jaeger` (a v2, que recebe OTLP direto), versões fixadas
   na task, publicadas há pelo menos duas semanas. O painel é um JSON
   versionado em `observability/grafana/dashboards/`, carregado pelo
   *provisioning* do Grafana junto com a fonte de dados.
7. **Avaliação:** perguntas em YAML (comentário por pergunta, legível na
   revisão do conjunto), 28 no total: 14 respondíveis (metade em
   português, metade em inglês), 4 do mesmo assunto sem resposta, 4 sem
   relação e 6 continuações de conversa. O código mora num source set
   próprio, `evaluation`, fora do jar da aplicação; os testes dele ficam
   em `src/test`, no pacote espelhado, e rodam no build. Detalhe no §7.

## 2. Versões e dependências novas

Fixadas na task de cada bloco, com a regra das duas semanas:

| Bloco | Dependência | Pra quê |
| --- | --- | --- |
| 2 | `spring-boot-starter-opentelemetry` (BOM do Boot) | Micrometer Tracing com a ponte pro OpenTelemetry e o exportador OTLP |
| 2 | `io.micrometer:micrometer-registry-prometheus` (BOM do Boot) | `/actuator/prometheus` |
| 2 | `spring-boot-starter-opentelemetry-test` (teste) | exportador em memória pra conferir os spans |
| 3 | `tools.jackson.dataformat:jackson-dataformat-yaml` (BOM do Boot, só no source set `evaluation`) | ler o conjunto de avaliação |
| 4 | plugins `jacoco` (do Gradle), `org.sonarqube`, `org.owasp.dependencycheck` | cobertura, Sonar, Dependency-Check |

## 3. Bloco 1 — Revisão (0.7.0)

**Como a revisão é feita.** Um domínio por vez, lendo produção e testes
juntos, contra cada seção da página. Os candidatos já vistos entram
primeiro (`DocumentIndexer` com uma implementação só, os três
`Thread.sleep` em testes, os três `return null`). Também entram os sinais
da §2 da página, levantados por script antes da leitura (método com mais
de ~30 linhas, classe com mais de ~300, mais de ~5 dependências, mais de
~4 parâmetros), pra nada escapar por cansaço.

**Formato do achado** (em `specs/007-acabamento/revisao.md`):

```
### R07 · clareza · §3 Interfaces
`indexing/service/DocumentIndexer.java`
Interface com uma implementação só (`EmbeddingIndexer`), sem troca
prevista em ADR nem no roadmap.
**Proposta:** juntar as duas numa classe `DocumentIndexer`.
**Decisão:** —
```

**Correções.** Depois que todos os achados de clareza tiverem decisão, as
correções viram tasks, uma por domínio (ou por achado, se for grande),
cada uma com o build verde e um commit. Bug ganha o teste que falha sem a
correção (A1). Nenhuma correção muda API, evento, schema ou mensagem
(RF3), fora o próprio bug.

## 4. Bloco 1 — Regras novas do `ArchitectureTest` (RF4)

| Regra | Seção da página | Como |
| --- | --- | --- |
| Sem injeção por campo (`@Autowired` em campo) na produção | §10 | `GeneralCodingRules.NO_CLASSES_SHOULD_USE_FIELD_INJECTION` |
| Classe de `util` é `final`, com construtor privado e só métodos e campos estáticos | §5 | `classes().that().resideInAPackage("..util")`; o que tem estado sai do `util` (revisão, R01 e R13) |
| `@Transactional` fora de controller | §10 | `noClasses().that().resideInAPackage("..controller..")` / métodos anotados |
| Nenhuma classe chamada `*Utils` ou `*Helper` | §5 | regra de nome |
| Sem `System.out`, `printStackTrace` nem `java.util.logging` | §11 | `GeneralCodingRules` |
| Teste de integração sem `@MockitoBean` e `@MockitoSpyBean` | §12 | campos de classes com `@IntegrationTest` |
| Teste sem `Thread.sleep` | §12 | `noClasses()` dos testes chamando `Thread.sleep`, fora os servidores falsos dos testes de timeout do LLM (revisão, R20) |

As regras de teste leem as classes de teste e ficam numa classe irmã,
`TestCodeArchitectureTest`, que importa só os testes; o `ArchitectureTest`
continua lendo só a produção, porque as regras dele valem pros mesmos
pacotes em que os testes moram. Uma regra que hoje falha só entra junto
com a correção que a faz passar.

## 5. Bloco 2 — Trace pelo outbox (RF6, ADR 0014)

O upload roda na thread da requisição, com o trace aberto pelo Spring MVC.
O evento é publicado depois, por outra thread (o publicador agendado), e a
mensagem do Kafka só levaria o trace do ciclo do publicador. Pra continuar
o trace do upload:

1. **`V6__outbox_trace_parent.sql`:** coluna `trace_parent varchar(55)`
   nula no `outbox_event` (os eventos de antes ficam sem).
2. **`Outbox.append`** pega o contexto do span atual pelo `Tracer` e o
   `Propagator` do Micrometer Tracing e grava o cabeçalho W3C
   (`traceparent`, `00-<trace id>-<span id>-01`). Sem span atual (o
   reprocesso também tem requisição; a V5 não tem), grava nulo.
3. **`OutboxPublisher`**, pra cada evento: abre uma observação
   `outbox publish` (`dka.outbox.publish`) com um `ReceiverContext` que lê
   o `trace_parent` guardado; o handler de propagação do Micrometer
   Tracing extrai o contexto e faz dele o pai do span. Um span aberto
   direto pelo `Tracer` não bastaria: o ciclo agendado já é uma observação,
   e a do `KafkaTemplate` nasceria filha dela. Atributos: o tópico, a chave
   (`outbox.key`, o id do documento), o tempo de espera no outbox e o
   resultado (`published`, `failed`). Sem `trace_parent`, o span fica no
   trace do ciclo, como antes. O `KafkaTemplate` com observação ligada
   (`spring.kafka.template.observation-enabled`) cria o span do envio
   dentro dela e põe o `traceparent` no cabeçalho da mensagem.
4. **Consumidor** com observação ligada
   (`spring.kafka.listener.observation-enabled`): lê o cabeçalho e
   continua o trace; a indexação roda dentro dele.

O resultado é um trace só, da requisição do upload até o `INDEXED`, mesmo
com minutos de Kafka fora no meio. O span do outbox mostra quanto o evento
esperou.

## 6. Bloco 2 — Métricas e spans

### 6.1 Classes

```
document/observability/
  DocumentStatusMetrics       @Scheduled a cada 30 s: conta por status no banco e
                              atualiza o gauge dka.documents (no domínio do documento:
                              em shared, o shared passaria a depender do document)
indexing/service/             observações em volta da indexação (extração, gravação)
                              e do resultado
infrastructure/ai/service/    observação de cada lote de embedding e o timer da
                              espera pelo limitador
chat/service/                 o contador do resultado (dka.questions); o AnswerRequest
                              leva o tipo (avulsa ou conversa)
retrieval/service/            observações do embedding e da busca da pergunta
                              (findRelevant, só o caminho da pergunta)
conversation/service/         observações da leitura do histórico e da reescrita
shared/config/                ObservationPredicate: sem observação nas tarefas
                              agendadas (o publicador a cada 2 s viraria dezenas de
                              traces vazios por minuto), no /actuator (a leitura do
                              Prometheus a cada 15 s) e nos filtros do Spring Security
                              (três spans iguais em toda requisição)
infrastructure/kafka/         observação da publicação (§5); OutboxMetrics, gauges
                              do outbox contados no banco como o dka.documents
infrastructure/ai/advisor/    contador das recusas do provedor (503)
```

As observações usam a API `Observation` do Micrometer, explícita no
código (`Observation.createNotStarted(...).observe(...)`), sem `@Observed`
nem AOP. Uma observação gera o timer e o span ao mesmo tempo. O
`ObservationRegistry` é abstração do Micrometer, não SDK de fornecedor, e
pode entrar nos domínios; o `ArchitectureTest` ganha a regra de que o
OpenTelemetry direto (`io.opentelemetry..`) só aparece em
`infrastructure` e `config`.

### 6.2 Métricas da aplicação (RF5)

| Métrica | Tipo | Etiquetas | Pergunta da spec |
| --- | --- | --- | --- |
| `dka.documents` | gauge | `status` | quantos em cada status |
| `dka.indexing` | timer (observação) | `outcome` (`indexed`, `failed`, `interrupted`, `discarded`) | duração p50/p95, quantos falharam |
| `dka.indexing.extract` (`type`), `dka.embedding.batch`, `dka.indexing.write` | timer (observação) | — | onde vai o tempo |
| `dka.embedding.rate.limit.wait` | timer | — | quanto é espera pelo limite |
| `dka.outbox.pending` | gauge | — | pendentes no outbox |
| `dka.outbox.oldest.age` | gauge (segundos) | — | há quanto tempo o mais velho espera |
| `dka.questions` | contador | `kind` (`standalone`, `conversation`), `outcome` (`answered`, `below.threshold`, `not.answered`) | perguntas e sem resposta |
| `dka.question.rewrite`, `dka.question.embedding`, `dka.question.retrieval`, `dka.question.history` | timer (observação) | — | duração por etapa |
| `dka.llm.provider.refusals` | contador | `reason` (`rate.limit`, `quota`, `unavailable`) | recusas do provedor |

Prontas, sem código: `gen_ai.client.token.usage` e
`gen_ai.client.operation` (Spring AI), `http.server.requests`, JVM,
HikariCP, e as do cliente do Kafka, que o Boot liga no consumidor e no
producer (o atraso do consumidor é
`kafka.consumer.fetch.manager.records.lag.max`).

**Cardinalidade (RNF1):** id de documento, conversa ou pessoa só como
valor de alta cardinalidade da observação, que vai pro span e nunca pra
métrica. O `uri` do `http.server.requests` já vem como o padrão
(`/v1/documents/{id}`), não como a URL com o id.

### 6.3 Log com o trace (RF8)

O Boot põe `traceId` e `spanId` no MDC e no padrão de correlação do log
(`logging.pattern.correlation`) quando o tracing está ligado. O
`logging.pattern.level` atual (com `[userId]`, `[conversationId]`,
`[documentId]`) continua como está; a task confere a linha final e ajusta
o padrão de correlação se ele duplicar ou sumir com o nível customizado.

### 6.4 Exportação e amostragem

- Amostragem de 100% (`management.tracing.sampling.probability: 1.0`):
  volume de demo, não de produção; o comentário no `application.yml` diz
  isso.
- Exportação OTLP pra `http://localhost:4318`, **desligada por padrão** e
  ligada por variável no `.env` (`OTEL_EXPORT_ENABLED`). Sem coletor no ar,
  o exportador do OpenTelemetry soltaria um erro a cada lote de spans
  (RNF3). A propriedade exata do Boot 4.1 é conferida na task.
- Métricas são lidas pelo Prometheus (pull): nada a desligar.

### 6.5 Perfil `observability` do compose

```
observability/
  prometheus.yml                    raspa host.docker.internal:8080/actuator/prometheus a cada 15 s
  grafana/provisioning/datasources/ Prometheus e Jaeger
  grafana/provisioning/dashboards/  aponta pra pasta dos painéis
  grafana/dashboards/dka.json       o painel: documentos, indexação, outbox, perguntas,
                                    provedor, HTTP, JVM
```

Os três serviços no `docker-compose.yml` com `profiles: [observability]`,
`mem_limit` em cada um, Grafana sem login (anônimo, só leitura, porta
3000), Jaeger com armazenamento em memória (porta 16686, OTLP em 4318).
`docker compose --profile observability up -d` sobe tudo; sem o perfil,
nada muda. Imagens: `prom/prometheus:v3.16.0`, `grafana/grafana:13.3.1`,
`jaegertracing/jaeger:2.23.0`. Pro p50 e p95 do painel, `dka.indexing`,
`dka.question.*` e as observações do LLM no Spring AI publicam os baldes
do histograma (`management.metrics.distribution.percentiles-histogram`).

O Prometheus lê no formato OpenMetrics (`scrape_protocols`), por dois
motivos. O primeiro é o `_created` de cada série: o contador nasce na
primeira medida (a primeira indexação depois da subida), o Prometheus o lê
já valendo 1, e o `rate()` não vê esse aumento; com o `_created` exposto
pela aplicação e o `created-timestamp-zero-ingestion` do Prometheus, entra
um zero no instante em que a série nasceu. O segundo são os exemplars: o
ponto de um gráfico de duração leva o id do trace de uma medida, e o
datasource do Prometheus no Grafana abre esse trace no Jaeger.

### 6.6 Alternativa registrada

**Porta de gerenciamento própria** (`management.server.port`): o
`/actuator` sairia da porta da API, e um gateway mal configurado não o
exporia. Não foi feita agora pelo custo descrito no §1.4; é a primeira
coisa a mudar num deploy de verdade, e o README diz isso.

## 7. Bloco 3 — Avaliação

### 7.1 Estrutura

```
src/evaluation/java/com/domainknowledge/evaluation/
  EvaluationRunner                  main: lê o conjunto, faz as perguntas, calcula, escreve o relatório
  model/        EvaluationSet       record do YAML; valida (A9)
                EvaluationQuestion, QuestionCategory, QuestionOutcome, ReturnedSource, MetricSummary
  service/      EvaluationSetReader lê o YAML (campo desconhecido e regra sem aspas são erro)
                EvaluationReport    relatório em Markdown
  integration/  EvaluationClient    HTTP (cliente do JDK): /v1/questions, /v1/conversations, /v1/search;
                                    503 com Retry-After → espera e repete
  util/         RuleMatcher         o trecho é da regra esperada?
                EvaluationMetrics   recall@5, MRR, citação, falso negativo, falso positivo, p50/p95 (A8)
src/evaluation/resources/evaluation/questions.yaml
src/test/java/com/domainknowledge/evaluation/   testes do RuleMatcher, das medidas e do conjunto
```

Os pacotes seguem os papéis da tabela do `docs/sdd.md`, e o
`ArchitectureTest` confere: as classes do source set entram no classpath
dos testes. A raiz `evaluation` fica só pro `EvaluationRunner`, como a raiz
da aplicação fica pro `main` dela.

O `build.gradle` cria o source set `evaluation` (depende só do Jackson e
do YAML, não do código da aplicação: fala com ela pela API), põe a saída
dele no classpath dos testes, e registra a task `evaluate` (`JavaExec`),
fora do `build`. Argumentos (`-P`): URL da aplicação (padrão
`http://localhost:8080`) e a pessoa e os grupos dos cabeçalhos (padrão
`avaliacao`, grupo `todos`). O log vai pro console pelo `slf4j-simple`, só
no runtime da avaliação: um Logback configurado no classpath dos testes
trocaria o log da aplicação neles.

### 7.2 Como cada medida sai

- **Recuperação:** pra cada respondível, `POST /v1/search` com a pergunta
  e `topK` 5; pra cada continuação, a mesma busca com a
  `rewrittenQuestion` que a conversa devolveu (o que a aplicação de fato
  buscou). A posição do primeiro trecho da regra esperada dá o recall@5 e
  o MRR. A busca não aplica o limiar, então a recuperação é medida
  separada dele; o efeito do limiar aparece no falso negativo. A busca
  roda também nas perguntas sem resposta, só pro relatório: o score do
  primeiro trecho mostra quão perto do limiar a pergunta chegou.
- **Resposta:** `POST /v1/questions` (ou a conversa, nas continuações): a
  resposta "cita certo" quando alguma fonte é da regra esperada.
- **Recusa:** nas sem resposta e sem relação, `answered: false` é acerto.
- **Regra esperada no trecho (`RuleMatcher`):** o número no começo de um
  parágrafo do trecho (a definição da regra: `702.19b Trample...`), e não
  uma referência no meio do texto ("see rule 702.19"). `702.19` aceita
  `702.19`, `702.19a`, `702.19b`...; não aceita `702.190`. Conferido
  contra os trechos reais na task.
- **Tempo e tokens:** tempo medido pelo cliente, só da requisição que
  respondeu (sem as esperas do `503`); tokens lidos do
  `/actuator/prometheus` antes e depois (`gen_ai.client.token.usage`, série
  `total`). Na continuação, os dois contam a partir da pergunta anterior.
- **Espera:** `503` com `Retry-After` espera e repete, até 10 tentativas;
  sem `Retry-After` (cota do dia, provedor fora) e os outros erros, a
  pergunta sai com o erro, fora das medidas, e a avaliação segue.

### 7.3 Relatório

`build/evaluation/<data-hora>.md`: a configuração (modelos, limiar,
top-k, janela do histórico), lida do `application.yml` e do `.env` que a
aplicação lê, com a variável de ambiente ganhando do `.env` como nela (um
argumento repetiria valores que podem mudar); os números por categoria, e
uma seção por pergunta errada com o que voltou (os trechos da busca e as
fontes da resposta, com o score e as regras de cada um, sem o texto). LLM
ou embedding fake marcam a execução como teste. A primeira execução, com a análise dos erros, é
copiada pra `docs/avaliacao.md`.

### 7.4 Cota

28 perguntas: 14 respondíveis + as do mesmo assunto que passam do
limiar + 6 continuações (reescrita + 2 respostas cada) ≈ 40 chamadas ao
LLM de ~3 mil tokens. No Groq (8 mil tokens por minuto), ~15 minutos; o
cliente espera os `503`. Embedding: uma por pergunta e por busca, ~70.
Medido na D2: 8 min 18 s, ~2.200 tokens por pergunta.

## 8. Bloco 4 — CI, Dependency-Check, Sonar

### 8.1 Workflow (`.github/workflows/ci.yml`)

| Job | Quando | O que faz |
| --- | --- | --- |
| `build` | push na `main` e PR | JDK 25 (Temurin), cache do Gradle, `./gradlew build jacocoTestReport`; Testcontainers usa o Docker do runner; relatório dos testes (se falharem) e da cobertura como artefatos |
| `build` (passo `SonarCloud`) | depois dos testes, fora do PR de fork | `./gradlew sonar` com o relatório do JaCoCo deste build; `SONAR_TOKEN` nos secrets. Passo do `build`, não job à parte: o job à parte rodaria os testes de novo (~4 min a mais) |
| `dependency-check` (workflow próprio, `dependency-check.yml`, pro badge dele) | push na `main`, PR da própria branch (o de fork não recebe secrets), semanal (cron) e sob demanda | `./gradlew dependencyCheckAnalyze`, `NVD_API_KEY` nos secrets, base do NVD em cache entre execuções; falha com CVSS ≥ 7; relatório como artefato |

O semanal existe porque vulnerabilidade nova aparece sem mudança no
código. Push em outra branch roda pelo PR dela, sem execução repetida. As
actions ficam fixadas pelo commit (com a versão no comentário), pra uma
tag movida não trocar o código que roda no CI; o JaCoCo, na 0.8.16, cobre
a aplicação e a avaliação.

### 8.2 Supressões

`config/dependency-check-suppressions.xml`, versionado. Cada supressão
com um comentário: o CVE, por que não se aplica (falso positivo) ou, pela
decisão 9 da spec, a versão que corrige e a data em que ela completa duas
semanas. A revisão de coerência de cada bloco confere as datas vencidas.

Só a `productionRuntimeClasspath` do Boot é analisada (o que vai no jar,
sem o `developmentOnly`): Lombok, as dependências dos testes e as da
avaliação não rodam em produção. O `skipTestGroups` fica desligado: o
plugin pula, sem avisar, toda configuração que herda de uma com "test" no
nome, e as do Boot herdam da `testAndDevelopmentOnly`; ligado, a análise
não olhava dependência nenhuma e dizia "0 vulnerabilidades". O OSS
Index fica desligado (pede conta da Sonatype), e os analisadores de .NET e
JavaScript também (não há o que analisar). A chave do NVD vem da variável
de ambiente ou do `.env`, como na aplicação.

### 8.3 Sonar

Projeto no SonarCloud ligado ao repositório, com a **análise automática
desligada** (a análise vem do CI, com a cobertura). Quality gate padrão
(80% de cobertura no código novo). Os achados da primeira análise vão
pra uma seção nova do `revisao.md`, classificados como na revisão; os
falsos positivos ficam ignorados no `build.gradle`
(`sonar.issue.ignore.multicriteria`), versionados com o motivo, e não
marcados à mão no painel. A análise cobre a avaliação também
(`sonar.sources` e `sonar.java.binaries` com os dois source sets).

### 8.4 O que depende de fora

- Chave do NVD (sem ela o Dependency-Check fica lento e limitado).
- Conta e token do SonarCloud, organização e chave do projeto.
- Push: o CI só roda no GitHub.

## 9. Configuração nova

```yaml
management:
  endpoints.web.exposure.include: health,prometheus
  tracing:
    sampling.probability: 1.0
    export.otlp.enabled: ${OTEL_EXPORT_ENABLED:false}
  opentelemetry.tracing.export.otlp.endpoint: ${OTEL_EXPORTER_OTLP_ENDPOINT:http://localhost:4318/v1/traces}
  # o starter traz o registro OTLP de métricas e a exportação de logs,
  # ligados por padrão: desligados (métrica pelo Prometheus, log no console)
  otlp.metrics.export.enabled: false
  logging.export.otlp.enabled: false
  prometheus.metrics.export.properties:
    "[io.prometheus.exporter.include_created_timestamps]": true   # o _created (§6.5)
  metrics.distribution.percentiles-histogram:
    dka.indexing: true
    dka.question: true
    gen_ai.client.operation: true
    spring.ai.chat.client: true
spring.kafka:
  template.observation-enabled: true
  listener.observation-enabled: true
logging.pattern:
  level: ... [%X{traceId}]   # ao lado de [userId], [conversationId], [documentId]
  correlation: ""            # sem o traceId-spanId do Boot, em branco nas linhas sem trace
```

O pom pai do Tika fixa o Micrometer na 1.17.2 e, importado depois do BOM
do Boot, ganharia da 1.17.3: o `build.gradle` importa a
`micrometer-bom` 1.17.3 depois dele.

## 10. Testes

- **A1, A2:** os testes de cada correção; `ArchitectureTest` com as
  regras do §4.
- **A3:** `MetricsIntegrationTest`: upload indexado e uma pergunta
  respondida e uma abaixo do limiar; lê o `/actuator/prometheus` e confere
  `dka.documents{status="INDEXED"}`, `dka.indexing_seconds_count`,
  `dka.outbox.pending`, `dka.questions` por resultado.
- **A4:** no mesmo scrape, nenhuma etiqueta das métricas `dka.*` com nome
  de id nem valor no formato de UUID.
- **A5:** `TracingIntegrationTest` com o exportador em memória
  (`InMemorySpanExporter`, bean do `support/` no contexto comum, pra não
  criar outro conjunto de containers): o trace id do span HTTP do upload é
  o mesmo do `outbox publish`, do envio e do consumo; com o Kafka pausado
  no upload, o mesmo depois de ele voltar.
- **A6:** pergunta numa conversa → spans de histórico, reescrita,
  embedding, busca e LLM no mesmo trace.
- **A7:** a linha de log de uma requisição tem o trace id (como o
  `ObservabilityIntegrationTest` confere o MDC hoje).
- **A8, A9:** testes do source set `evaluation` em `src/test`.
- O tracing e as métricas nos testes: o `@IntegrationTest` ganha a
  configuração que os liga (o Boot desliga a exportação nos testes por
  padrão), uma vez, no contexto comum.

## 11. Ordem de trabalho (base do `tasks.md`)

1. **T0 — Revisão (0.7.0):** revisão completa → `revisao.md`, sem
   código; decisão dos achados de clareza; correções por domínio (as
   tasks entram no `tasks.md` depois das decisões); regras do
   `ArchitectureTest`; versão 0.7.0.
2. **T1 — Observabilidade (0.8.0):** dependências e exposição; trace pelo
   outbox (V6, ADR 0014); métricas e spans da indexação; da pergunta e da
   conversa; perfil do compose e painel; D1; versão 0.8.0.
3. **T2 — Avaliação (0.9.0):** source set, conjunto e medidas; cliente e
   relatório; D2 com análise; versão 0.9.0.
4. **T3 — Segurança e qualidade (1.0.0):** JaCoCo e workflow do build;
   Dependency-Check e supressões; Sonar e os achados; README final e D3;
   versão 1.0.0.

## 12. Riscos

- **Exportador OTLP sem coletor:** erro no log a cada lote se a
  exportação ficar ligada sem o Jaeger; por isso desligada por padrão
  (§6.4).
- **Observação mudando comportamento:** a observação do Kafka mexe no
  cabeçalho da mensagem; o consumidor lê o corpo com o
  `ErrorHandlingDeserializer` e não olha cabeçalho, mas os testes do
  outbox e do consumidor confirmam (RNF6).
- **Contexto de teste:** ligar tracing só em parte dos testes criaria
  outro contexto (outros containers). Tudo no `@IntegrationTest` comum.
- **Base do NVD:** a primeira carga leva de 10 a 30 minutos mesmo com a
  chave; o cache do Actions evita repetir. Instabilidade do NVD derruba o
  job, não o build.
- **Memória do perfil:** medida na D1; se passar de ~300 MB, os
  `mem_limit` e a retenção do Prometheus descem.
- **Avaliação instável:** o LLM não é determinístico; a mesma pergunta
  pode citar diferente entre execuções. O relatório registra uma execução
  e diz isso; repetir 3 vezes e tirar a média fica como melhoria.
