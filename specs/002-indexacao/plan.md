# Plano técnico — Fatia 2, indexação (spec 002)

Derivado da spec 002 v0.2.2. Aqui fica o "como"; o "por quê" das escolhas
maiores está nos ADRs 0007 (modelo e acesso ao provedor) e 0008 (tabela
própria de trechos). Nomes de código em inglês.

## 1. Respostas ao §8 da spec

1. **O lote conta como uma requisição?** Não: medido na T001 (§15), cada
   trecho do lote conta como uma requisição, no limite por minuto e na cota
   do dia. O lote (`batchEmbedContents`) continua, porque economiza ida e
   volta HTTP, mas não economiza cota: indexar as regras completas gasta
   ~500 da cota de 1.000 por dia, como a spec já previa. O tempo também não
   muda: quem manda nele é o limite de tokens por minuto (~250 mil ÷ 27 mil
   ≈ 9 min).
2. **Consumidor vivo durante minutos:** uma mensagem por `poll`
   (`max.poll.records=1`) e `max.poll.interval.ms` de 30 min no consumidor
   da indexação (§9). Alternativas no §9.

## 2. Versões e dependências novas

Todas publicadas há pelo menos duas semanas em 30/11/2026; nomes e versões
conferidos na T002.

| Peça | Versão | Pra quê |
| --- | --- | --- |
| `org.apache.tika:tika-bom` | 4.2.0 (a mesma do `tika-core`) | Alinha as versões do Tika. Entra por `mavenBom`, e o `tika-core` deixa de declarar versão. |
| `tika-parser-pdf-module` | pelo BOM | Texto do PDF, página a página (PDFBox por baixo). |
| `tika-parser-microsoft-module` | pelo BOM | Texto do DOCX (POI por baixo). |
| Cliente HTTP do Gemini | — | `RestClient` do Spring, que já vem no `spring-boot-starter-webmvc`. Sem SDK do Google nem Spring AI (ADR 0007). |
| Vetor no JDBC | — | Sem biblioteca: o vetor vai como texto (`'[0.1,0.2,...]'`) com `cast(? as vector)`. |

O Spring AI fica fora desta fatia. A fatia 3 decide se usa o `ChatClient`
dele pro LLM; o embedding continua pelo adaptador próprio de qualquer jeito.

## 3. Medição antes do código (T001)

Precisa de uma chave do Gemini no `.env` (`GEMINI_API_KEY`), criada pelo
Andrews no AI Studio. Um script `curl` fora do repositório (scratchpad),
que lê a chave do `.env` sem imprimir:

1. **Lote conta como uma requisição?** Dois lotes de 60 textos curtos
   (~10 tokens cada) no mesmo minuto. Se o lote valer 60 requisições, o
   segundo estoura o limite de 100 por minuto e volta `429`; se valer 1,
   os dois passam. Gasta no máximo ~120 da cota do dia.
2. **Corpo do `429`.** Guardar o JSON (se a medição 1 der `429`) pra o
   teste do adaptador: os detalhes `QuotaFailure` (qual cota: por minuto
   ou por dia) e `RetryInfo` (quanto esperar).
3. **Pedido do `gemini-embedding-2`:** confirmar `outputDimensionality: 768`
   e o formato do prefixo de tarefa no texto (§6.2); conferir se o vetor
   volta normalizado (só informativo: a busca usa cosseno, que não depende
   disso).
4. **Tamanho máximo do lote** aceito pela API (o adaptador corta abaixo).

O resultado está no §15 e fixou o `batch-size` do §11.

## 4. Pacotes e classes novas

```
document/            (sem mudança)
ingestion/           (sem mudança)
indexing/
  config/       IndexingProperties, EmbeddingDimensionCheck (§10)
  controller/   ChunkController           GET /v1/documents/{id}/chunks (RF9)
  exception/    TextExtractionException, NoExtractableTextException
  model/        TextSection               uma página do PDF, ou o DOCX inteiro
                Chunk                     trecho sem vetor: sai do TextChunker,
                                          volta na leitura e na API
                NewChunk                  trecho com vetor, pra gravar
                SimilarChunk              resultado da busca, com o score
  repository/   ChunkRepository           JdbcTemplate (sem JPA: tipo vector)
  service/      DocumentIndexingService   (muda: transação do RF5)
                DocumentIndexer           (muda: devolve os trechos)
                EmbeddingIndexer          (substitui o ChecksumOnlyIndexer)
                TextExtractor             Tika
                TextChunker               divisão pura (A8)
                ChunkWriter               grava trechos + INDEXED, uma transação
                ChunkQueryService         leitura pros outros pacotes
query/               (novo; a fatia 3 acrescenta o LLM aqui)
  config/       SearchProperties
  controller/   SearchController          POST /v1/search (RF10)
  exception/    InvalidSearchException    topK fora da faixa (400)
  model/        SearchRequest, SearchResult
  service/      SemanticSearchService
infrastructure/ai/   (novo)
  config/       EmbeddingProperties, GeminiProperties,
                EmbeddingConfiguration    escolhe real ou fake
  exception/    EmbeddingException e filhas (§6.4),
                EmbeddingInterruptedException  desligamento no meio de uma espera
  integration/  EmbeddingIntegration (interface, ADR 0006),
                GeminiEmbeddingIntegration, FakeEmbeddingIntegration
  model/        EmbeddingPurpose (DOCUMENT, QUERY)
  service/      EmbeddingService          lote, limite, espera no 429
                EmbeddingRateLimiter      janela de 1 min (RPM e TPM)
shared/util/         TokenEstimator       tokens estimados por caractere (§6.4)
                     Sleeper              espera injetável, bean ao lado do Clock
                     ShutdownAwareSleeper o Sleeper da aplicação: acorda no desligamento (§9)
                     DurationFormat       duração legível no log (§6.4)
```

- Propriedades em records com `@ConfigurationProperties`, registrados pelo
  `@ConfigurationPropertiesScan` da aplicação: sem uma classe de
  configuração por pacote só pra ligar as propriedades.

- Dono da tabela `chunk`: `indexing`. O `query` lê pelo
  `ChunkQueryService`, nunca pelo repositório (ADR 0002).
- `GET /v1/documents/{id}/chunks` fica em `indexing.controller`: o mesmo
  arranjo da fatia 1, com controllers diferentes no mesmo prefixo pra não
  criar ciclo entre pacotes.
- A busca usa `JOIN` com `document` (status `INDEXED`) no SQL do
  `ChunkRepository`. É a única leitura da tabela de outro pacote, e é
  justamente o que o ADR 0008 defende (o filtro de permissão da fatia 4 vai
  ser outro `JOIN`).

## 5. Extração (`TextExtractor`, RF1, RF2)

- Parser escolhido pelo tipo gravado no upload (`PDFParser` ou
  `OOXMLParser`), não o `AutoDetectParser`. O tipo já foi decidido na
  fatia 1, e detectar de novo esconde erro: com o `AutoDetectParser`, o ZIP
  com nome `.docx` vira texto vazio sem exceção; com o `OOXMLParser`
  direto, lança `TikaException` ("Error creating OOXML extractor"). Visto
  na T003. No Tika 4, o `parse` recebe `TikaInputStream`, não
  `InputStream`.
- Um `ContentHandler` próprio acompanha os `<div class="page">` que o
  parser de PDF emite: cada página vira uma
  `TextSection(page, text)`. DOCX não tem página: uma seção só, com
  `page = null`.
- Sem os marcadores do PDF (`PDFParserConfig.setExtractBookmarksText(false)`):
  o Tika extrai o sumário lateral do leitor como texto no fim do documento,
  e ele só repete os títulos. Nas regras completas eram ~695 mil caracteres
  na última página, 959 trechos em vez de 570 (visto na D2).
- Limite de caracteres no handler (`indexing.extraction.max-chars`,
  padrão 5 milhões): proteção contra arquivo que expande demais. As regras
  completas têm ~1 milhão.
- Erros, todos **não retentáveis** (`FAILED` na hora, sem as 3 tentativas
  do error handler):
  - `TikaException`, inclusive `EncryptedDocumentException` (PDF com
    senha) e pacote corrompido (o ZIP com nome `.docx`, A4) →
    `TextExtractionException` com a causa.
  - Texto vazio depois de tirar espaço (PDF escaneado ou em branco, A3) →
    `NoExtractableTextException` ("o documento não tem texto extraível;
    PDF escaneado precisa de OCR, fora do escopo").
- Efeito na fatia 1 (visto na T002): com o módulo do Office no classpath,
  o `ContentTypeDetector` abre o pacote OOXML. DOCX sem extensão, ou
  renomeado pra `.pdf`, passa a ser aceito como DOCX (vale o conteúdo, como
  a spec 001 RF1 pede); antes era recusado. Um ZIP qualquer chamado `.docx`
  não tem a estrutura do Office, o nome decide, e ele segue passando no
  upload e falhando aqui (A4).
- A conferência do SHA-256 da fatia 1 continua: o `EmbeddingIndexer` lê o
  original do storage uma vez, guarda os bytes (até 20 MB, limite do
  upload), confere o hash e só então extrai.

## 6. Embeddings

### 6.1 Interface (`EmbeddingIntegration`, ADR 0006)

```java
public interface EmbeddingIntegration {
    String model();        // "gemini-embedding-2" ou "fake", gravado no trecho (RNF3)
    List<float[]> embed(List<String> texts, EmbeddingPurpose purpose);
}
```

A dimensão não faz parte da interface: os dois adaptadores leem
`ai.embedding.dimensions` (o Gemini manda como `outputDimensionality`, o
fake gera o vetor desse tamanho), e a checagem do §10 compara a propriedade
com o banco.

Uma chamada = um lote. Quem divide em lotes e respeita limite é o
`EmbeddingService`; o adaptador só fala HTTP e traduz erro.

### 6.2 Gemini (`GeminiEmbeddingIntegration`)

- `POST {base-url}/models/gemini-embedding-2:batchEmbedContents`, chave no
  cabeçalho `x-goog-api-key` (nunca na URL, que vai pro log).
- Cada texto num `request` próprio, com seu `content` (um `content` com
  vários `parts` geraria um vetor só, da junção) e
  `outputDimensionality: 768`.
- **Documento × pergunta (RF4):** o modelo 2 não aceita `taskType`; a
  tarefa vai como prefixo no texto. Formato da documentação, confirmado na
  T001: trecho como `title: none | text: <trecho>`, pergunta como
  `task: search result | query: <pergunta>`. O prefixo fica só no
  adaptador: o trecho gravado no banco é o texto limpo.
- Timeouts do `RestClient`: 5 s pra conectar, 60 s pra responder. Uma
  chamada travada não pode segurar o consumidor até o `max.poll.interval.ms`.
- Normalização: não precisa. A busca usa distância de cosseno (`<=>`), que
  ignora o tamanho do vetor.

### 6.3 Fake (`FakeEmbeddingIntegration`)

- Sem chave (`ai.gemini.api-key` vazia), a aplicação sobe com o fake e
  avisa no log (RNF2).
- Vetor de 768 posições gerado por um `SplittableRandom` com semente tirada
  do SHA-256 do texto, depois normalizado. Mesmo texto, mesmo vetor; textos
  diferentes, vetores quase perpendiculares (A9).
- **Ignora o `purpose`:** é isso que faz o A12 funcionar (a pergunta igual
  ao texto de um trecho gera o mesmo vetor, score 1).
- Não tem limite nem cota. Os testes do A7 e do A10 usam um dublê que
  responde o que o cenário manda (§13).

### 6.4 Limite e erro (`EmbeddingService`, `EmbeddingRateLimiter`, RF7)

- **Lotes:** `batch-size` trechos por chamada (padrão 20, ~10 mil tokens:
  um lote sozinho cabe folgado nos 30 mil por minuto).
- **Limitador:** um bean só, compartilhado pelas 3 threads do consumidor.
  Janela deslizante de 60 s com o que foi gasto (requisições e tokens
  estimados). Antes de cada lote, espera até os dois caberem. Limites
  configurados com 10% de folga: 90 requisições e 27 mil tokens por minuto.
  **Cada trecho do lote conta como uma requisição** (medido na T001, §15):
  um lote de 20 gasta 20 do limite por minuto e 20 da cota do dia.
- **Tokens estimados** por caractere: `ceil(chars / 4)`. Medido na T001
  com o `countTokens` do próprio modelo: o recorte 702 tem 27.665
  caracteres e 6.922 tokens, 4,00 por token. A estimativa acerta; quem dá
  a folga é o limite configurado 10% abaixo do real.
- **Erros que o adaptador traduz:**

  | Resposta | Exceção | O que acontece |
  | --- | --- | --- |
  | `429` de cota por minuto | `EmbeddingRateLimitedException(retryAfter)` | O `EmbeddingService` espera o `RetryInfo` (ou 60 s) e repete o lote; até 5 vezes. |
  | `429` de cota por dia (`QuotaFailure` com "PerDay" no id da cota) | `EmbeddingQuotaExhaustedException` | Sobe direto: `FAILED` com "cota diária do provedor de embedding esgotada; reenvie o documento amanhã" (RF7, A10). |
  | `5xx`, timeout | `EmbeddingUnavailableException` | O `EmbeddingService` repete com espera de 2, 4 e 8 s; depois sobe. |
  | outro `4xx` (chave inválida volta `400` com `API_KEY_INVALID`, não `401`) | `EmbeddingRequestException` | Sobe direto (chave errada, pedido inválido). |

- **Todas as `EmbeddingException` são não retentáveis no error handler do
  Kafka.** O `EmbeddingService` já esperou e repetiu o que valia a pena.
  Repetir o documento inteiro pelo Kafka (3 vezes) gastaria de novo todos
  os lotes: nas regras completas, até 4 × ~500 requisições, mais que a cota
  do dia.
- Todas as esperas (limitador, `429`, `5xx`) passam pelo `Sleeper`
  (`shared.util`, bean ao lado do `Clock`): o teste troca por um que só
  avança o relógio. No desligamento da aplicação (D2), a espera acaba na
  hora e a thread sai com `EmbeddingInterruptedException`. Ela fica fora
  da hierarquia da `EmbeddingException` de propósito: o documento não
  falhou, só não terminou, e não pode ir pra `FAILED` (§9).
- Log (RNF5), com o `documentId` pelo MDC: a cada lote,
  `Lote 7/25 pronto (textos: 140/500, tempo: 41 s)`; a cada espera, o
  motivo e quanto tempo; no fim, o resumo (lotes, tempo, quantas esperas
  pelo limite e quanto tempo esperando), e o serviço de indexação fecha
  com o tempo total do documento.

## 7. Trechos (`TextChunker`, RF3)

Função pura: recebe as `TextSection` e devolve `TextChunk(index, content,
pageStart, pageEnd)`.

1. Divide cada seção em parágrafos (linha em branco). Cada parágrafo leva a
   página da seção.
2. Junta parágrafos em ordem até o alvo (`target-tokens` 500 ≈ 2.000
   caracteres pela estimativa do §6.4). O parágrafo que não cabe abre o
   trecho seguinte.
3. Parágrafo maior que o alvo sozinho: quebra em frases (`BreakIterator`
   de sentença); frase maior que o alvo: corte seco no último espaço antes
   do limite.
4. **Sobreposição:** o trecho novo começa com as últimas frases do anterior
   até ~`overlap-tokens` (50 ≈ 200 caracteres), sem cortar frase.
5. Página: `pageStart` = página do primeiro pedaço do trecho, `pageEnd` =
   do último; `null` no DOCX.
6. Texto curto vira um trecho só; texto vazio, nenhum (A8). Espaços
   repetidos e hifenização de quebra de linha do PDF são normalizados antes.
7. **Parágrafo partido pelo PDF** (visto na T202): o Tika às vezes vê fim de
   parágrafo no meio de uma frase, por espaçamento irregular ou na virada
   de página. Parágrafo que termina sem pontuação final, seguido de outro
   que começa com minúscula, vira um só; o trecho cita as duas páginas.

Medido na T202 com 500/50: a política de viagens dá 5 trechos; o recorte
702 dá 18. A 702.19 inteira (trample, ~4.300 caracteres com os exemplos)
não cabe num trecho de ~2 mil: a 702.19a fecha um trecho e a 702.19b fica
inteira no seguinte (páginas 7 e 8 do recorte). A D3 confirma se a busca
acha esses trechos.

## 8. Indexação passo a passo (`DocumentIndexingService`)

1. Igual à fatia 1: busca o documento, confere a versão, assume
   (`claimForProcessing`).
2. `EmbeddingIndexer.index(document)` (o `DocumentIndexer` agora devolve
   `List<NewChunk>`):
   1. lê o original e confere o SHA-256;
   2. extrai (§5);
   3. divide (§7);
   4. gera os vetores (§6), todos antes de gravar qualquer coisa
      (decisão 4 da spec: tudo ou nada).
3. `ChunkWriter.replaceAndMarkIndexed(document, chunks)`, numa transação:
   1. `markIndexed` (`PROCESSING → INDEXED`). O `UPDATE` trava a linha do
      documento até o fim da transação;
   2. se não mudou nada (outro processamento terminou antes, ou o
      documento virou `FAILED`), sai sem gravar trecho;
   3. apaga os trechos daquele documento e versão (sobra de processamento
      que caiu entre o insert e o commit não existe, mas o `delete` deixa o
      passo idempotente por construção);
   4. insere todos em lote (`JdbcTemplate.batchUpdate`).
4. Qualquer erro antes do commit desfaz tudo: o documento continua
   `PROCESSING` sem trecho, e o error handler decide (A6).

Dois processamentos em paralelo do mesmo documento (rebalanceamento,
RF8): os dois geram vetores, o primeiro a chegar no passo 3 trava a linha e
grava; o segundo espera o lock, o `UPDATE` não acha mais `PROCESSING` e ele
sai sem gravar (A5). Custo: os embeddings do segundo foram gerados à toa.

## 9. Kafka (RF8)

No consumidor do grupo `indexing` (`spring.kafka.consumer.properties`):

- `max.poll.records: 1`: cada `poll` traz uma mensagem, então o intervalo
  entre `poll`s é o tempo de um documento só.
- `max.poll.interval.ms: 1800000` (30 min): as regras completas levam
  ~8 min, mais esperas de `429`. Custo: um consumidor travado de verdade
  leva até 30 min pra sair do grupo. Os timeouts do HTTP (§6.2) evitam a
  trava mais provável.
- O heartbeat roda em outra thread do cliente (`session.timeout.ms`); não
  muda.

Alternativas descartadas:

- **Pausar a partição e processar em outra thread** (`pause`/`resume` do
  container): consumidor vivo sem aumentar o intervalo, mas o offset passa
  a ser confirmado fora da thread do listener, e o `ack-mode: record` da
  fatia 1 deixa de valer. Complexidade que não se paga com 3 partições e
  documentos de minutos.
- **Quebrar a indexação em várias mensagens** (um evento por lote de
  trechos): resolveria também o "retomar de onde parou", mas mexe no
  tudo ou nada do ADR 0003. Fica no backlog junto com a retomada.

Error handler (`IndexingKafkaConfiguration`): entram como não retentáveis
`TextExtractionException`, `NoExtractableTextException` e
`EmbeddingException` (com as filhas). O `ChecksumOnlyIndexer` sai; a
`ChecksumMismatchException` continua.

**Desligamento no meio da indexação.** No Spring Kafka 4.1.2, o `stop()`
do container não interrompe a thread do listener: marca o container como
parado e espera até 10 s (`shutdownTimeout`). Uma espera de até 60 s pelo
limite do provedor seguraria o desligamento, e o listener seguiria rodando
com o banco já fechado. Por isso:

- o `Sleeper` da aplicação é o `ShutdownAwareSleeper`, que acorda toda
  espera no `ContextClosedEvent` (publicado antes de os containers pararem)
  e não deixa as seguintes começarem;
- a `EmbeddingInterruptedException` fica retentável no error handler: o
  back-off (`stoppableSleep`) sai na hora com o container parado, a
  mensagem é reposicionada sem confirmar o offset e volta na próxima
  subida, com o documento ainda em `PROCESSING`;
- se mesmo assim ela chegar ao `MarkFailedRecoverer`, ele lança de volta em
  vez de marcar `FAILED` (recoverer que falha = mensagem não recuperada);
- o `IngestionConsumer` limpa a marca de interrupção da thread antes de
  deixar a exceção subir: quem para o container é o Spring Kafka, e com a
  marca o cliente do Kafka falhava ao fechar (visto na D2).

O que o `Sleeper` não alcança é uma chamada HTTP em andamento (até 60 s de
timeout; um lote leva ~1 s): ela termina, e o resultado se perde junto com
o resto.

## 10. Banco (migration V2)

```sql
create extension if not exists vector;

-- Trecho de um documento indexado, com o embedding (ADR 0008).
create table chunk (
    id               uuid primary key,
    document_id      uuid         not null references document (id) on delete cascade,
    document_version integer      not null,
    chunk_index      integer      not null,
    content          text         not null,
    page_start       integer,
    page_end         integer,
    embedding        vector(768)  not null,
    embedding_model  varchar(100) not null,
    created_at       timestamptz  not null,
    constraint uk_chunk_document_version_index unique (document_id, document_version, chunk_index)
);

-- Busca por similaridade de cosseno (operador <=>).
create index idx_chunk_embedding on chunk using hnsw (embedding vector_cosine_ops);
```

- **`id` determinístico:** UUID v3 (por nome) de
  `documentId:version:index`, como a arquitetura §5 já previa.
- **Dimensão no tipo da coluna:** `vector(768)`. Na subida, o
  `EmbeddingDimensionCheck` (em `indexing`, dono da tabela) lê a dimensão
  da própria coluna (`atttypmod` de `chunk.embedding` no `pg_attribute`) e
  compara com `ai.embedding.dimensions`; diferente, a subida falha com
  mensagem clara. O 768 fica escrito só na migration e no `application.yml`,
  sem um terceiro lugar no Java. Trocar de dimensão = migration nova +
  reindexar (RNF3).
- **`embedding_model`** grava o modelo; a busca filtra por ele, então
  vetores de outro modelo nunca são comparados com a pergunta.
- **HNSW:** índice de vizinhos aproximados. Com dezenas a centenas de
  trechos, o Postgres faz varredura sequencial e nem usa o índice; ele está
  aí pra o desenho valer com volume. Com filtro no `WHERE`, o pgvector 0.8
  pode devolver menos que *k* resultados pelo índice; se a fatia 3 sentir
  isso, liga `hnsw.iterative_scan`.

Consulta da busca (`ChunkRepository.findSimilar`):

```sql
select c.document_id, d.title, c.chunk_index, c.content, c.page_start, c.page_end,
       1 - (c.embedding <=> cast(:query as vector)) as score
  from chunk c
  join document d on d.id = c.document_id and d.version = c.document_version
 where d.status = 'INDEXED' and c.embedding_model = :model
 order by c.embedding <=> cast(:query as vector)
 limit :k
```

## 11. Configuração

```yaml
spring:
  kafka:
    consumer:
      properties:
        max.poll.records: 1
        max.poll.interval.ms: 1800000

ai:
  embedding:
    dimensions: 768
    batch-size: 20               # cada trecho conta como uma requisição (T001)
    requests-per-minute: 90      # limite do plano gratuito (100) com folga
    tokens-per-minute: 27000     # limite (30 mil) com folga
    max-rate-limit-retries: 5
  gemini:
    api-key: ${GEMINI_API_KEY:}  # vazia = embedding fake (RNF2)
    base-url: https://generativelanguage.googleapis.com/v1beta
    embedding-model: gemini-embedding-2

indexing:
  chunk:
    target-tokens: 500
    overlap-tokens: 50
  extraction:
    max-chars: 5000000

search:
  default-top-k: 5
  max-top-k: 20
```

`.env.example` ganha `GEMINI_API_KEY=` vazia (RNF6). Propriedades em
records com `@ConfigurationProperties` e `@Validated`, como o
`StorageProperties`, registrados pelo `@ConfigurationPropertiesScan` (§4).

## 12. API

**`GET /v1/documents/{id}/chunks?page=0&size=20`** (RF9)

- `PagedModel<Chunk>` (o mesmo formato do `GET /v1/documents`), ordenado
  por `chunk_index`. O `Chunk(index, content, pageStart, pageEnd)` vai
  direto na resposta, sem DTO à parte: não tem vetor nem nada interno.
- Documento inexistente → `404` (o `DocumentNotFoundException` da fatia 1,
  pelo `DocumentQueryService`). Existe mas não está `INDEXED` → página
  vazia.

**`POST /v1/search`** (RF10)

```json
{ "query": "como funciona trample?", "topK": 5 }
```

```json
{
  "results": [
    { "documentId": "…", "documentTitle": "Regras 702", "chunkIndex": 9,
      "content": "702.19. Trample …", "pageStart": 152, "pageEnd": 153,
      "score": 0.83 }
  ]
}
```

- `query` vazia ou em branco → `400` (Bean Validation, Problem Details da
  fatia 1); acima de 2.000 caracteres também (pergunta, não documento).
  `topK` ausente → `default-top-k`; menor que 1 ou maior que
  `max-top-k` → `400`, dizendo o máximo.
- `SemanticSearchService`: embedding da pergunta pelo
  `EmbeddingService.embedQuery` (`QUERY`), depois
  `ChunkQueryService.findSimilar(vetor, modelo, k)`. Cada resultado é o
  `SimilarChunk` direto, sem DTO à parte.
- A pergunta é uma requisição só e não espera o limitador nem repete: o
  `embedQuery` chama a integração direto. Provedor com `429` → `503` com
  `Retry-After` (segundos, arredondado pra cima); cota do dia esgotada →
  `503` dizendo isso; provedor fora → `503`. Busca não deve prender a
  requisição por um minuto. O limitador não conta a pergunta: a folga de
  10% e o `429` da indexação cobrem.
- `score` = similaridade de cosseno (1 = mesmo sentido). Sem limiar de
  corte nesta fatia: a fatia 3 decide (arquitetura §6).

## 13. Testes

| Critério | Tipo | Como |
| --- | --- | --- |
| A1, A2 | Integração | Upload da política de viagens (PDF e DOCX) pela API; espera `INDEXED`; confere quantidade, ordem, página (só PDF), dimensão e `embedding_model = fake`. |
| A3, A4 | Integração | Fixture `blank.pdf` (página sem texto) e o ZIP com nome `.docx`; `FAILED` em menos de 4 s (sem os retries do error handler, como na fatia 1). |
| A5 | Integração | Indexa, devolve o documento pra `PROCESSING` à mão e publica o evento de novo: mesma quantidade de trechos, mesmos ids. |
| A6 | Integração | `ChunkWriter` com o 2º trecho num vetor de outra dimensão, recusado pelo banco no meio do insert: nenhum trecho, documento não `INDEXED`. |
| A7, A10 | Integração | `@TestConfiguration` troca o `EmbeddingIntegration` por um dublê roteirizado (em todos os testes de integração, pra não criar outro contexto; sem roteiro, igual ao fake): `429` por minuto duas vezes e depois responde → `INDEXED`; `429` de cota do dia → `FAILED` com a mensagem, uma chamada só. A espera vem na exceção (`retryAfter`), então o dublê manda esperar milissegundos. |
| A7, A10 (adaptador) | Unitário HTTP | `GeminiEmbeddingIntegration` com `MockRestServiceServer` ligado ao `RestClient.Builder`, sem contexto Spring (o adaptador não é bean sozinho: quem cria é a `EmbeddingConfiguration`, então o `@RestClientTest` não o acharia), e os corpos guardados na T001 (`src/test/resources/gemini/`): traduz cota por minuto, cota por dia, `5xx`, timeout, chave inválida; confere cabeçalho da chave, prefixos e um `content` por texto. |
| A8 | Unitário | `TextChunker`: alvo, sobreposição, parágrafo preservado, frase gigante, página de início e fim, texto curto, texto vazio. |
| A9 | Unitário | `FakeEmbeddingIntegration`. |
| A11 | Integração + `@WebMvcTest` | Trechos em ordem e sem vetor; `404`; documento não indexado → vazio. |
| A12 | Integração | Busca com o texto exato de um trecho da política: ele em primeiro com score ~1; trecho de documento em `PROCESSING` (inserido à mão) nunca aparece; `query` vazia → `400`; `topK` acima do máximo → `400`. |
| — | Unitário | `EmbeddingRateLimiter` com `Clock` controlado: espera quando a janela enche (requisições e tokens), libera quando sai da janela. |

- **Fixtures novas** em `src/test/resources/fixtures/`:
  `travel-policy.pdf` e `travel-policy.docx` (política de viagens
  fictícia, ~1.200 palavras, 9 seções; o PDF tem 4 páginas), `blank.pdf` (uma página sem texto),
  `protected.pdf` (com senha, RF2; acrescentada na T201) e
  `not-a-docx.docx` (ZIP qualquer). Gerados por um script Python
  (`scripts/fixtures/generate_fixtures.py`, com `reportlab` pro PDF e
  `python-docx` pro DOCX, versões fixas, rodado com
  `uv run --with ...` sem instalar nada), a partir do texto em
  `scripts/fixtures/travel-policy.md`. Ferramentas diferentes do PDFBox e
  do POI que o Tika usa pra ler: o teste prova a extração, não a ida e
  volta da mesma biblioteca. Script e texto versionados, pra regenerar.
- Testes do `TextChunker` e do fake não sobem Spring.
- O build continua sem rede externa e sem chave (RNF1): o perfil de teste
  força `ai.gemini.api-key` vazia.

## 14. Ordem de trabalho (base do `tasks.md`)

| Bloco | Tasks |
| --- | --- |
| T0 Preparação | T001 medição com o Gemini (§3, precisa da chave); T002 dependências do Tika e propriedades; T003 fixtures novas. |
| T1 Banco | T101 migration V2 + `ChunkRepository` (insert, delete, página, similaridade). |
| T2 Texto | T201 `TextExtractor` (A3, A4 no unitário); T202 `TextChunker` (A8). |
| T3 Embeddings | T301 interface + fake + seleção por chave (A9, RNF2); T302 limitador; T303 `EmbeddingService` (lote, espera, erros); T304 adaptador Gemini (teste HTTP com `MockRestServiceServer`). |
| T4 Indexação | T401 `EmbeddingIndexer` + `ChunkWriter` + error handler + Kafka (A1–A7, A10); T402 log de progresso (RNF5). |
| T5 API | T501 trechos (A11); T502 busca (A12). |
| T6 Demo e fechamento | T601 recorte 702 e `demo.http`; T602 D1; T603 D3; T604 D2; T605 README, arquitetura, CHANGELOG, versão 0.2.0. |

## 15. Operação e demo

- **Recorte 702** (D1, D3), gerado do PDF completo com o `poppler-utils`:

  ```
  pdfseparate -f 146 -l 154 comprehensive-rules.pdf /tmp/p-%03d.pdf
  pdfunite /tmp/p-*.pdf keyword-abilities-702.pdf
  ```

  Páginas 146 a 154 da versão 20261106 = regras 702.1 a 702.22. Outra versão
  das regras pode deslocar as páginas: conferir com
  `pdftotext -f N -l N comprehensive-rules.pdf -`.
- D2 com as regras completas gasta cerca de metade da cota do dia, mais o
  que já tinha sido gasto antes de derrubar a aplicação (o reprocessamento
  gera tudo de novo): derrubar lá pela metade soma ~750 da cota.

**Resultado da T001** (30/11/2026, plano gratuito, `gemini-embedding-2`):

- `GET /models/gemini-embedding-2`: limite de 8.192 tokens por texto;
  métodos `embedContent`, `countTokens` e `asyncBatchEmbedContent` (o
  `batchEmbedContents` síncrono não aparece na lista, mas funciona).
- Lote de 3 textos com `outputDimensionality: 768`: `200` em 0,6 s, vetores
  de 768 posições **já normalizados** (norma 1,0000).
- Prefixos: trecho de trample (`title: none | text: ...`) × pergunta "how
  does trample work?" (`task: search result | query: ...`) = cosseno
  0,814; × pergunta sem relação (capital da França) = 0,475. Faixa útil
  pra pensar o limiar da fatia 3: relacionado ~0,8, sem relação ~0,5.
- **Lote conta por trecho:** dois lotes de 60 no mesmo minuto; o primeiro
  `200` (1,6 s), o segundo `429` na hora, cota
  `EmbedContentRequestsPerMinutePerUserPerProjectPerModel-FreeTier`, valor
  100. Gasto da medição: ~65 da cota do dia.
- Corpo do `429`: `error.status = RESOURCE_EXHAUSTED`, com detalhes
  `QuotaFailure` (`quotaId`, `quotaValue`) e `RetryInfo`
  (`retryDelay: "34s"`). **Sem cabeçalho `Retry-After`**: o tempo vem só
  do `RetryInfo`.
- Lote vazio: `400 INVALID_ARGUMENT`. Chave inválida: `400
  INVALID_ARGUMENT` com `ErrorInfo.reason = API_KEY_INVALID` (não `401`).
- Tokens: recorte 702 com 27.665 caracteres = 6.922 tokens (4,00 por
  token). As regras completas (~985 mil caracteres) dão ~250 mil tokens,
  um pouco acima dos ~220 mil estimados na spec: ~9 min no limite por
  minuto, ~500 trechos.
- Tamanho máximo do lote: não medido. Com cada trecho contando como uma
  requisição, um lote acima de 100 nunca passa no limite por minuto; o
  `batch-size` 20 fica bem abaixo.
- Respostas guardadas em `src/test/resources/gemini/`:
  `rate-limit-per-minute.json` e `invalid-api-key.json` reais;
  `quota-per-day.json` **derivado** do primeiro, trocando o `quotaId` por
  `EmbedContentRequestsPerDayPerUserPerProjectPerModel-FreeTier` (esgotar a
  cota de verdade custaria o dia). O adaptador reconhece a cota do dia por
  `PerDay` no `quotaId`; a D2 era a chance de ver a resposta real, mas o
  limitador segurou tudo e nenhum `429` apareceu.

**Resultado das demos** (03 e 04/12/2026, plano gratuito):

- **D1, recorte 702:** 9 páginas, 18 trechos, um lote, `INDEXED` em 4 s.
  Primeira chamada real ao Gemini sem ajuste no adaptador.
- **D3:** "como funciona trample?" traz os trechos da 702.19b em 1º e 2º
  (0,756 e 0,703) e o do título com a 702.19a em 4º; first strike e
  deathtouch fora do top 5. Em inglês, a mesma ordem com scores maiores
  (0,835 no 1º). Faixa do score: ~0,7–0,85 relacionado, ~0,6–0,65 o resto
  do recorte (todo ele sobre habilidades de combate).
- **D2, regras completas:** 313 páginas, 570 trechos, 29 lotes, 17 esperas
  pelo limite de tokens (10 min 31 s de 11 min 17 s): quem manda no tempo
  é o limite por minuto, como o §1 previa. Duas quedas no meio (SIGINT):
  documento `PROCESSING` sem trecho, o mesmo evento volta na subida
  seguinte, JVM fora em até 3 s. No fim, 570 trechos com 570 índices
  distintos. Achados corrigidos no caminho: marcadores do PDF (§5) e a
  marca de interrupção na thread do listener, que fazia o cliente do Kafka
  falhar ao fechar (o `IngestionConsumer` limpa a marca, §9).

## 16. Riscos

- **Formato do `429` e do prefixo:** o adaptador depende de detalhes da API
  que a documentação descreve pouco. A T001 grava respostas de verdade
  antes do código.
- **Modelo novo:** `gemini-embedding-2` é de abril de 2026. Se mudar de
  comportamento, o plano B é o `gemini-embedding-001` (ADR 0007), que exige
  só trocar configuração e reindexar.
- **Estimativa de tokens por caractere:** texto com muito número ou
  símbolo gera mais tokens por caractere. A folga de 10% e o tratamento do
  `429` por minuto cobrem o erro.
- **Tika 4 recente:** nomes de módulo e o formato das páginas no XHTML
  conferidos na T002 com as fixtures.
- **RAM:** o PDF completo das regras (2,4 MB) vira ~1 MB de texto e ~500
  vetores de 768 floats (~1,5 MB): cabe folgado.
