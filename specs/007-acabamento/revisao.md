# Revisão do código — Fatia 7 (spec 007, RF1)

Revisão de todo o código pelas regras do
[`docs/boas-praticas.md`](../../docs/boas-praticas.md), na versão 0.6.0
(commit `2411e8b`). Cada achado tem severidade (§13 da página), a seção
que ele fere, onde está, o problema, a correção proposta e a decisão:

- **bug** e **risco** nascem "corrigir";
- **clareza** fica em aberto até a decisão, achado a achado;
- **gosto** fica anotado, sem correção.

Os 12 de clareza foram aprovados pra correção; cada decisão diz a task
que corrige.

**Como foi feita.** Antes da leitura, um script levantou os sinais da §2
da página (método com mais de ~30 linhas, classe com mais de ~300, mais de
~5 dependências, mais de ~4 parâmetros, parâmetro booleano, aninhamento
fundo), `return null`, `Thread.sleep`, `@MockitoBean`, `@Autowired`,
`catch` vazio e `TODO`; a tabela do fim diz o que cada sinal virou. O
código de produção (152 classes, ~7,2 mil linhas) foi lido inteiro, um
domínio por vez. Nos testes (90 classes, ~9,9 mil linhas), foram lidos o
`support/` e os pontos levantados por busca: esperas fixas, dublês em
teste de integração, critério da spec citado no javadoc e classes de
produção sem teste.

## Resumo

| Severidade | Achados |
| --- | --- |
| bug | 1 (R18) |
| risco | 1 (R14) |
| clareza | 12 |
| gosto | 8 |

## shared

### R01 · clareza · §5 Utilitários

`shared/util/Sleeper.java`, `shared/util/ShutdownAwareSleeper.java`

O `shared.util` é só pra função pura, sem estado. O `ShutdownAwareSleeper`
tem estado (o `CountDownLatch`) e escuta o desligamento
(`ApplicationListener`); o `Sleeper` é a interface de costura que o teste
troca, par do `Clock`. A regra de `util` que vai pro `ArchitectureTest`
(plan §4) falharia com os dois.

**Proposta:** mover os dois pra `shared.service`, onde ficam as interfaces
que o resto da aplicação usa (tabela do `docs/sdd.md`).
**Decisão:** corrigir (T005).

### R02 · gosto · §10 Spring

`shared/security/GatewayAuthenticationEntryPoint.java`,
`shared/security/GatewayGroupsDetailsSource.java`

Construtor escrito à mão só pra guardar os campos; o resto do projeto usa
`@RequiredArgsConstructor`. Não são beans (a `SecurityConfiguration` cria
os dois), então nada quebra. O `GatewayHeaderAuthenticationFilter`
precisa do construtor dele (chama os setters da classe mãe).

**Proposta:** `@RequiredArgsConstructor` nos dois.
**Decisão:** anotado.

## document

Sem achado próprio; os comentários desatualizados do `Document` e do
`DocumentStatus` estão no R22.

## ingestion

### R03 · clareza · §6 Só o que é preciso agora

`ingestion/service/DocumentUploadService.java` (`REQUEUEABLE`),
`ingestion/model/UploadResult.java` (`Accepted`)

Depois da spec 006 v0.6.2, só `FAILED` volta pra fila. O conjunto
`REQUEUEABLE = Set.of(FAILED)` ficou com um elemento, e o javadoc ainda
fala em "nesses estados". O javadoc do `UploadResult.Accepted` diz
"duplicado em `RECEIVED`/`FAILED` que voltou pra fila", o que não vale
mais pra `RECEIVED`.

**Proposta:** `existing.getStatus() != FAILED` no lugar do conjunto, e o
javadoc do `Accepted` só com `FAILED`.
**Decisão:** corrigir (T007).

### R04 · clareza · §8 Código limpo (comentário)

`ingestion/service/DocumentUploadService.java:140`

"O objeto que **gravamos** acima fica órfão": primeira pessoa, contra a
regra dos textos versionados (impessoal). É o único caso no código.

**Proposta:** "O objeto gravado acima fica órfão (inofensivo)."
**Decisão:** corrigir (T007).

### R05 · gosto · §2 Responsabilidade, §8 Código limpo

`ingestion/service/DocumentUploadService.java`,
`ingestion/controller/DocumentUploadController.java`

- `storeRegisterAndEnqueue` tem 5 parâmetros (sinal da §2). O nome é o
  exemplo que a página aceita, e os parâmetros são o que o `upload` já
  calculou; um `record` só pra isso não ajuda a ler.
- `store` devolve `null` de dentro da lambda pra caber no
  `ContentReader<T>`; o idioma do Java pra "nada" num genérico, mas um
  `ContentConsumer` evitaria o `null`.
- `@Size(max = 255)` no título e `MAX_FILENAME = 255` na mesma classe: o
  mesmo tamanho de coluna, um com nome e outro sem.

**Decisão:** anotado.

## indexing

### R06 · clareza · §3 Interfaces e abstração

`indexing/service/DocumentIndexer.java`, `indexing/service/EmbeddingIndexer.java`

Interface com uma implementação só, sem troca prevista em ADR nem no
roadmap: é o caso que a §3 diz pra não criar. Nasceu na fatia 1, quando o
indexador era um stub que a fatia 2 trocou; a troca já aconteceu.

**Proposta:** uma classe só, `DocumentIndexer` (o conteúdo do
`EmbeddingIndexer`), sem a interface.
**Decisão:** corrigir (T008).

### R07 · gosto · §8 Código limpo (constante com nome)

`indexing/config/IndexingKafkaConfiguration.java`

As tentativas do consumidor (`3`, `1_000`, `2.0`) estão em número solto,
explicadas no javadoc logo acima.

**Proposta:** constantes `MAX_RETRIES`, `INITIAL_INTERVAL`, `MULTIPLIER`.
**Decisão:** anotado.

### R08 · gosto · §8 Código limpo (comentário)

`indexing/repository/ChunkRepository.java`

Usa `JdbcTemplate` e `JdbcClient` lado a lado sem dizer por quê (o
`JdbcClient` não tem insert em lote, e o `batchUpdate` é do
`JdbcTemplate`).

**Proposta:** uma linha no javadoc do `insertAll`.
**Decisão:** anotado.

## retrieval, chat e conversation

### R09 · clareza · §2 Responsabilidade

`chat/service/QuestionRewriter.java`, `chat/service/QuestionAnsweringService.java`,
`chat/service/PromptBuilder.java`

O `QuestionRewriter` chama dois métodos estáticos de outras classes: o
`QuestionAnsweringService.usage` (formata os tokens pro log) e o
`PromptBuilder.history` (formata o histórico pro prompt). Pra entender a
reescrita, é preciso abrir o serviço da resposta; e uma mudança no log da
resposta muda o da reescrita sem aparecer. O `read(Resource)` também está
copiado nas duas classes (segunda cópia: pode ficar, §4).

**Proposta:** `usage` sai do `QuestionAnsweringService` pra um utilitário
do `chat` (`chat.util.TokenUsage.describe`, função pura com dois usos);
`history` continua no `PromptBuilder`, que é de quem monta prompt, mas
como método público documentado pra esse uso.
**Decisão:** corrigir (T009).

### R10 · gosto · §8 Código limpo (nomes)

`chat/service/QuestionAnsweringService.java`

Duas sobrecargas de `answer` com tipos de pedido diferentes
(`QuestionRequest` e `AnswerRequest`) deixaram o `any()` do Mockito
ambíguo na fatia 5 (resolvido com `any(QuestionRequest.class)`).

**Proposta:** se um dia incomodar de novo, `answerStandalone`.
**Decisão:** anotado.

### R11 · gosto · §2, §8

`conversation/service/ConversationService.java`,
`conversation/repository/ConversationRepository.java`,
`conversation/config/ConversationProperties.java`

- `ask` tem 43 linhas (sinal da §2), mas é uma sequência linear (janela,
  reescrita, resposta, gravação) que lê de cima a baixo; quebrar em
  métodos só criaria saltos.
- `ConversationRepository.append` tem 5 parâmetros, todos necessários.
- O MDC aparece como `MDC.MDCCloseable ignored` aqui e como
  `var logContext` no resto do código.
- O mínimo de 1 hora do `expireAfter` está no construtor do record; o
  `@DurationMin(hours = 1)` do Hibernate Validator deixaria a validação
  toda em anotação, como nas outras propriedades.

**Decisão:** anotado.

## infrastructure

### R12 · clareza · §4 Repetição

`infrastructure/ai/translator/GeminiChatErrorTranslator.java`,
`OpenAiChatErrorTranslator.java`, `GenericChatErrorTranslator.java`,
`indexing/messaging/MarkFailedRecoverer.java` (`causedBy`),
`document/service/DocumentLifecycle.java` (`violates`),
`indexing/service/TextExtractor.java` (`translate`)

Seis laços descendo a cadeia de causas de uma exceção, três deles com o
mesmo `MAX_CAUSE_DEPTH = 20` copiado. É a mesma forma bem depois da
terceira vez (§4).

**Proposta:** `shared.util.Causes.chain(Throwable)`, um `Stream` da
exceção e das causas (com o teto contra ciclo), e cada lugar filtra o que
procura (`Causes.chain(e).anyMatch(DeserializationException.class::isInstance)`).
**Decisão:** corrigir (T006).

### R13 · clareza · §5 Utilitários

`infrastructure/ai/util/PortableOutputConverter.java`

Está em `util`, mas é uma classe instanciada que estende o
`BeanOutputConverter` do Spring AI, não uma função pura. Mesma situação
do R01, e a mesma regra do `ArchitectureTest` falharia.

**Proposta:** mover pra `infrastructure.ai.integration`, com os outros
adaptadores do provedor (o conversor adapta o schema da resposta ao que os
provedores aceitam).
**Decisão:** corrigir (T005). Na correção, o destino virou um papel novo,
`infrastructure.ai.converter`: o `chat` usa o conversor, e a regra do ADR
0010 (o `chat` não depende de `infrastructure.ai.integration`, onde está o
cliente de embedding) falharia. O conversor também não é cliente de
sistema externo, que é o que o `integration` guarda.

### R14 · risco · §11 Logs

`infrastructure/kafka/messaging/OutboxPublisher.java` (`publishOnSchedule`)

O `catch` do ciclo pega qualquer `RuntimeException` e loga `ERROR` com o
stack trace. O comentário diz que é "um listener do domínio falhou", mas
com o **Postgres fora** a transação nem abre
(`CannotCreateTransactionException`), e o publicador solta um `ERROR` com
stack trace a cada 2 s enquanto o banco estiver fora: a mesma enxurrada
que a fatia 6 tirou do Kafka (`5568238`). A §11 pede aviso uma vez e
depois de tempos em tempos.

**Proposta:** a falha do ciclo entra no mesmo controle da falha do Kafka:
a primeira vira `WARN` com a causa (sem stack trace), as seguintes no
máximo uma vez por minuto, e a volta é avisada; o listener do domínio que
falha continua `ERROR` com stack trace (é bug, não ambiente). Comentário
corrigido. Teste unitário com a transação falhando por ciclos seguidos.
**Decisão:** corrigir (T004).

### R15 · clareza · §8 Código limpo (ausência)

`infrastructure/ai/integration/GeminiEmbeddingIntegration.java` (`errorBody`)

Devolve `null` quando o corpo do erro não é JSON, e quem chama testa
`error == null` duas vezes. É a busca que pode não achar, onde a §8 pede
`Optional`.

**Proposta:** `Optional<ErrorBody>`.
**Decisão:** corrigir (T010).

### R16 · clareza · §11 Logs

`infrastructure/kafka/service/OutboxCleaner.java`

"publicados há mais de {} dias" com `retention().toDays()`: com uma
retenção configurada abaixo de um dia (12 h, por exemplo), o log diz "há
mais de 0 dias".

**Proposta:** o `DurationFormat` ganha horas e dias (`7 d`, `12 h`) e o
log usa ele.
**Decisão:** corrigir (T010).

### R17 · gosto · §8 Código limpo (ausência)

`infrastructure/ai/config/GeminiChatConfiguration.java` (`client`)

`client(apiKey, timeout, null)`: o `null` quer dizer "o endereço do
Google", e só o teste passa outro.

**Proposta:** duas assinaturas, uma sem o endereço.
**Decisão:** anotado.

## Testes

### R18 · bug · §12 Testes

`test/.../shared/util/ShutdownAwareSleeperTest.java` (`shutdownWakesAPendingSleep`)

O teste espera 100 ms com `Thread.sleep` e então dispara o desligamento,
supondo que a outra thread já está dormindo. Se ela ainda não começou, o
`sleep` dela lança `InterruptedException` pelo outro caminho ("depois do
desligamento, nenhuma espera começa", que tem teste próprio), e o teste
passa sem provar o caso do nome: a espera **em andamento** que acorda.
Falha pelo motivo errado, ou melhor, passa pelo motivo errado.

**Proposta:** guardar a thread da espera e aguardar, com o Awaitility,
até ela estar em `TIMED_WAITING`; só então disparar o desligamento.
**Decisão:** corrigir (T003).

### R19 · clareza · §12 Testes

16 classes de teste sem o critério da spec no javadoc. Algumas não têm
critério nenhum (`DurationFormatTest`, `ContentHasherTest`); as outras
têm, e não citam:

| Teste | Critério |
| --- | --- |
| `MarkFailedRecovererTest` | spec 001, RF7 |
| `IngestionConsumerTest` | spec 002, desligamento (plan 002 §9) |
| `DocumentLifecycleIntegrationTest` | spec 001, RF6; spec 006, RF2 |
| `ContentTypeDetectorTest` | spec 001, RF1 |
| `TextExtractorTest` | spec 002, RF1 e RF2 |
| `EmbeddingRateLimiterTest` | spec 002, RF7 |
| `GeminiErrorReaderTest` | spec 002, RF7; spec 003, RF7 |
| `PortableOutputConverterTest` | plan 003 §6.4 |
| `EmbeddingDimensionCheckIntegrationTest` | plan 002 §10 |
| `KafkaHealthIndicatorIntegrationTest`, `StorageHealthIndicatorIntegrationTest` | spec 001, RNF4 |
| `S3IntegrationTest`, `InfrastructureIntegrationTest` | spec 001, RF1 |

**Proposta:** uma linha de javadoc em cada uma das da tabela.
**Decisão:** corrigir (T011).

### R20 · gosto · §12 Testes

`test/.../infrastructure/ai/config/GeminiChatClientTest.java`,
`OpenAiCompatibleChatClientTest.java`

`Thread.sleep` dentro do servidor HTTP falso, pra simular o provedor
lento no teste do timeout. Não é espera do teste pela condição (o que a
§12 proíbe): é o dublê demorando de propósito. A regra "teste sem
`Thread.sleep`" do `ArchitectureTest` (plan §4) precisa de uma exceção pra
esses dois.

**Proposta:** a regra exclui os dois, com o motivo no `because`.
**Decisão:** anotado.

## Transversal

### R21 · clareza · §8 Código limpo (ausência)

`shared/model/Caller.java`, `ingestion/model/UploadRequest.java`,
`document/model/NewDocument.java`, `document/model/Document.java`,
`ingestion/service/DocumentUploadService.java`

Coleção que pode chegar nula, cada lugar de um jeito: o `Caller` lança
`NullPointerException` com `groups` nulo (`Set.copyOf`); o `UploadRequest`
e o `NewDocument` aceitam `groups` nulo ("nulo ou vazio, só o dono lê"),
e quem usa testa (`request.groups() == null ? List.of() : ...` no upload,
`data.groups() == null ? ...` no `Document.received`). O `AnswerRequest`
já faz do jeito da §8: nulo vira vazio no construtor do record.

**Proposta:** os três records trocam nulo por vazio no construtor
compacto, como o `AnswerRequest`, e os testes de nulo saem de quem usa.
**Decisão:** corrigir (T007).

### R22 · clareza · §8 Código limpo (comentário)

Comentários que ficaram pra trás quando o plano mudou:

| Onde | Diz | Hoje |
| --- | --- | --- |
| `document/model/Document.java` (`version`) | "fatia 6: nova versão do mesmo documento" | nova versão está no backlog |
| `indexing/service/DocumentIndexingService.java` | "Evento de outra versão do documento (fatia 6). Por enquanto não acontece." | backlog; continua não acontecendo |
| `indexing/messaging/MarkFailedRecoverer.java` | "A DLQ ... fica pra fatia 6" | backlog |
| `document/model/DocumentStatus.java` (`RECEIVED`) | "evento ainda não confirmado pelo Kafka" | evento esperando no outbox |
| `ingestion/model/DocumentUploadedEvent.java` (`eventId`) | "pra rastreio e idempotência" | só rastreio: a idempotência vem do status do documento (spec 001, RF6) |
| `infrastructure/kafka/messaging/OutboxPublisher.java` (`publishOnSchedule`) | "Um listener do domínio falhou" | também o banco fora (R14) |

**Proposta:** corrigir as seis frases.
**Decisão:** corrigir (T004, o do `OutboxPublisher`; T007, os outros cinco).

## Sinais do script

| Sinal | Onde | Virou |
| --- | --- | --- |
| método > 30 linhas | `ConversationService.ask` (43) | R11, gosto |
| método > 30 linhas | `EmbeddingIndexer.index` (33), `MarkFailedRecoverer.accept` (31), `EmbeddingService.embed` e `embedBatch` (31) | sem achado: no limite, um passo por bloco |
| método > 30 linhas | `DocumentResponse` (33) | falso positivo: record com builder |
| > 4 parâmetros | `DocumentUploadService.storeRegisterAndEnqueue`, `ConversationRepository.append` | R05, R11, gosto |
| > 4 parâmetros | `support/ChunkFixtures.documentWithChunk` | sem achado: fixture de teste |
| > 5 dependências | `OutboxPublisher` (6) | sem achado: cada uma é um passo do ciclo |
| parâmetro booleano | `LlmAnswer`, `QuestionResult`, `ConversationQuestionResult` | falso positivo: campo de record |
| aninhamento fundo | `OutboxRepository` (l. 46) | falso positivo: lambda do mapeamento |
| `return null` | `GeminiEmbeddingIntegration.errorBody` | R15 |
| `return null` | `DocumentUploadService.store` | R05, gosto |
| `return null` | `GatewayHeaderAuthenticationFilter` | sem achado: contrato do Spring Security ("sem principal") |
| `Thread.sleep` | `ShutdownAwareSleeperTest` | R18, bug |
| `Thread.sleep` | `GeminiChatClientTest`, `OpenAiCompatibleChatClientTest` | R20, gosto |
| `@MockitoBean` | só nos `@WebMvcTest` dos controllers | sem achado: a §12 proíbe em integração |
| `@Autowired` | só em campos de teste | sem achado: a §10 permite em teste |
| `catch` vazio, `TODO`, `System.out` | nenhum | — |

## Conferido, sem achado

- **Transações e locks:** conferidos na revisão da fatia 6 (T303), sem
  mudança desde então.
- **Dependência pra dentro:** o domínio não importa SDK de fornecedor,
  Spring Security nem MongoDB fora dos pacotes permitidos (o
  `ArchitectureTest` confere).
- **Logs:** nenhum texto de pergunta, resposta, reescrita ou documento;
  segredos fora (a chave do Gemini vai no cabeçalho, não na URL).
- **Erros:** uma exceção por caso, HTTP só no `ApiExceptionHandler`, erro
  de fornecedor traduzido na fronteira.
- **Builder e imutabilidade:** records com `@Builder`, entidade sem setter,
  `List.copyOf` nos construtores.

## Sonar (T303)

Primeira análise do SonarCloud: a automática, sobre o `c06c6fb` (10
ocorrências em 8 achados, `S01` a `S08`), e a primeira pelo build, com os
binários, a cobertura e o código da avaliação (`S09`; 91,4% de cobertura,
quality gate passando, nenhum hotspot). Mesma régua da revisão: bug e
risco corrigidos; clareza decidida achado a achado (os dois aprovados);
gosto anotado; falso
positivo ignorado na configuração do Sonar (`build.gradle`), com o
motivo.

| Severidade | Achados |
| --- | --- |
| risco | 1 (S01) |
| clareza | 2 (S05, S06) |
| gosto | 3 (S02, S03, S04) |
| falso positivo | 3 (S07, S08, S09) |

### S01 · risco · java:S8786 (regex com retrocesso)

`indexing/service/TextExtractor.java` (`tidy`)

`replaceAll("[ \\t]+\n", "\n")` recomeça em cada espaço de uma sequência
sem quebra de linha: o tempo cresce com o quadrado do tamanho. Medido: 40
mil espaços, 8 s; 80 mil, 34 s. O texto vem do arquivo enviado (até 5
milhões de caracteres), e um arquivo assim prenderia a thread da
indexação por horas.

**Correção:** `indexing.util.ExtractedText.tidy`, uma passada linha a
linha (tempo linear), com o teste de um milhão de espaços em menos de 2 s.
**Decisão:** corrigido (T303).

### S02 · gosto · java:S8786 (regex com retrocesso)

`MetricsIntegrationTest.java` (`LABEL`)

A mesma regra na regex que lê as etiquetas do `/actuator/prometheus` no
teste. A entrada é a saída da própria aplicação, curta.
**Decisão:** anotado.

### S03 · gosto · java:S2142 (`InterruptedException` sem reinterromper)

`infrastructure/ai/advisor/ProviderErrorAdvisor.java` (`sleep`)

A interrupção ali é a aplicação desligando (o `ShutdownAwareSleeper`
acorda a espera), e a pergunta termina com `503`. A marca não volta pra
thread de propósito, porque ela ainda escreve a resposta HTTP; o javadoc
do método já diz isso.
**Decisão:** anotado.

### S04 · gosto · java:S6218 (record com array sem `equals`)

`indexing/model/NewChunk.java` (`embedding`),
`infrastructure/ai/integration/GeminiEmbeddingIntegration.java`
(`ContentEmbedding`)

O `equals` do record compara o array pela referência. Nenhum dos dois é
comparado nem usado como chave: são dados de passagem até o banco.
**Decisão:** anotado.

### S05 · clareza · java:S1845 (nomes que só diferem na caixa)

`infrastructure/ai/service/EmbeddingRateLimiter.java`

A constante `WINDOW` (a duração, 1 min) e o campo `window` (a fila do uso
recente) se leem como a mesma coisa.

**Proposta:** o campo vira `recentUsage`.
**Decisão:** corrigido (T303).

### S06 · clareza · java:S1845 (nomes que só diferem na caixa)

`infrastructure/ai/integration/FakeEmbeddingIntegration.java`

A constante `MODEL` e o método `model()` (da interface) devolvem o mesmo
valor com o mesmo nome.

**Proposta:** a constante vira `MODEL_NAME`.
**Decisão:** corrigido (T303).

### S07 · falso positivo · plsql:CharVarchar

`db/migration/V1__create_document.sql` (`sha256 char(64)`)

O Sonar lê os `.sql` como PL/SQL do Oracle e sugere `VARCHAR2`, que não
existe no PostgreSQL. `char(64)` é o tamanho exato do SHA-256 em
hexadecimal.
**Decisão:** as regras de PL/SQL ficam ignoradas nos `.sql`.

### S08 · falso positivo · java:S5693 (limite de upload acima de 8 MB)

`application.yml` (`max-file-size: 20MB`, `max-request-size: 21MB`)

A regra pede pra conferir se o limite é seguro. O limite existe e é o da
spec 001 (RF1): documentos de até 20 MB, como as regras completas em PDF;
quem chama passa antes pelo gateway (ADR 0011).
**Decisão:** ignorado no `application.yml`, com o motivo.

### S09 · falso positivo · java:S4502 (CSRF desligado)

`shared/config/SecurityConfiguration.java`

CSRF explora a credencial que o navegador manda sozinho, o cookie de
sessão. A API não tem sessão (`STATELESS`) nem cookie: quem chama vem nos
cabeçalhos do gateway (ADR 0011), que uma página de outro site não
consegue pôr na requisição.
**Decisão:** ignorado no `SecurityConfiguration`, com o motivo no código.
