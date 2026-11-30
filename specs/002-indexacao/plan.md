# Plano técnico — Fatia 2, indexação (spec 002)

Derivado da spec 002 v0.2.0. Aqui fica o "como"; o "por quê" das escolhas
maiores está nos ADRs 0007 (modelo e acesso ao provedor) e 0008 (tabela
própria de trechos). Nomes de código em inglês.

## 1. Respostas ao §8 da spec

1. **O lote conta como uma requisição?** O código não depende da resposta:
   os trechos vão sempre em lote (`batchEmbedContents`), e o limitador conta
   requisições e tokens como o provedor contar. A resposta só muda dois
   números de configuração (tamanho do lote e quantas requisições cada lote
   vale), medidos na T001 antes de qualquer código (§3). O tempo de
   indexação das regras completas não muda: quem manda nele é o limite de
   tokens por minuto (~220 mil ÷ 30 mil ≈ 8 min), não o de requisições.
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

O resultado vira uma nota no fim deste plan (§15) e fixa o
`requests-per-batch` e o `batch-size` do §11.

## 4. Pacotes e classes novas

```
document/            (sem mudança)
ingestion/           (sem mudança)
indexing/
  controller/   ChunkController           GET /v1/documents/{id}/chunks (RF9)
  exception/    TextExtractionException, NoExtractableTextException
  model/        ExtractedText, TextSection, TextChunk, NewChunk,
                ChunkResponse, SimilarChunk
  repository/   ChunkRepository           JdbcTemplate (sem JPA: tipo vector)
  service/      DocumentIndexingService   (muda: transação do RF5)
                DocumentIndexer           (muda: devolve os trechos)
                EmbeddingIndexer          (substitui o ChecksumOnlyIndexer)
                TextExtractor             Tika
                TextChunker               divisão pura (A8)
                ChunkWriter               grava trechos + INDEXED, uma transação
                ChunkQueryService         leitura pros outros pacotes
query/               (novo; a fatia 3 acrescenta o LLM aqui)
  controller/   SearchController          POST /v1/search (RF10)
  model/        SearchRequest, SearchResult
  service/      SemanticSearchService
infrastructure/ai/   (novo)
  config/       EmbeddingProperties, EmbeddingConfiguration (escolhe real ou fake)
  exception/    EmbeddingException e filhas (§6.4)
  integration/  EmbeddingIntegration (interface, ADR 0006),
                GeminiEmbeddingIntegration, FakeEmbeddingIntegration
  model/        EmbeddingPurpose (DOCUMENT, QUERY)
  service/      EmbeddingService          lote, limite, espera no 429
                EmbeddingRateLimiter      janela de 1 min (RPM e TPM)
```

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

- `AutoDetectParser` do Tika com um `ContentHandler` próprio que acompanha
  os `<div class="page">` que o parser de PDF emite: cada página vira uma
  `TextSection(page, text)`. DOCX não tem página: uma seção só, com
  `page = null`.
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
- A conferência do SHA-256 da fatia 1 continua: o `EmbeddingIndexer` lê o
  original do storage uma vez, guarda os bytes (até 20 MB, limite do
  upload), confere o hash e só então extrai.

## 6. Embeddings

### 6.1 Interface (`EmbeddingIntegration`, ADR 0006)

```java
public interface EmbeddingIntegration {
    String model();        // "gemini-embedding-2" ou "fake", gravado no trecho (RNF3)
    int dimensions();      // 768
    List<float[]> embed(List<String> texts, EmbeddingPurpose purpose);
}
```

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
  O lote vale `requests-per-batch` requisições (1 ou `batch-size`,
  conforme a T001).
- **Tokens estimados** por caractere: `ceil(chars / 4)`. Medido no corpus:
  ~985 mil caracteres pra ~220 mil tokens (4,5 por token); dividir por 4
  superestima um pouco, a favor da folga.
- **Erros que o adaptador traduz:**

  | Resposta | Exceção | O que acontece |
  | --- | --- | --- |
  | `429` de cota por minuto | `EmbeddingRateLimitedException(retryAfter)` | O `EmbeddingService` espera o `RetryInfo` (ou 60 s) e repete o lote; até 5 vezes. |
  | `429` de cota por dia (`QuotaFailure` com "PerDay" no id da cota) | `EmbeddingQuotaExhaustedException` | Sobe direto: `FAILED` com "cota diária do provedor de embedding esgotada; reenvie o documento amanhã" (RF7, A10). |
  | `5xx`, timeout | `EmbeddingUnavailableException` | O `EmbeddingService` repete com espera de 2, 4 e 8 s; depois sobe. |
  | `400`, `401`, `403` | `EmbeddingRequestException` | Sobe direto (chave errada, pedido inválido). |

- **Todas as `EmbeddingException` são não retentáveis no error handler do
  Kafka.** O `EmbeddingService` já esperou e repetiu o que valia a pena.
  Repetir o documento inteiro pelo Kafka (3 vezes) gastaria de novo todos
  os lotes: nas regras completas, até 4 × ~500 requisições, mais que a cota
  do dia.
- A espera do limitador é interrompível: no desligamento da aplicação
  (D2), a thread sai na hora em vez de esperar o fim da janela.
- Log (RNF5): a cada lote, `lote 7/25, 140 trechos, 41 s`; a cada espera,
  o motivo e quanto tempo.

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

O tamanho final (500/50) se confirma na D1 com o recorte 702: conferir se
a 702.19 inteira (trample) cabe num trecho e se a D3 acha a regra.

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
- **Dimensão no tipo da coluna:** `vector(768)`. Na subida, a aplicação
  confere se a dimensão do provedor configurado é 768 e falha com mensagem
  clara se não for. Trocar de dimensão = migration nova + reindexar (RNF3).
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
    batch-size: 20               # fixado na T001
    requests-per-batch: 20       # 1 se o lote contar como uma requisição (T001)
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
`StorageProperties`.

## 12. API

**`GET /v1/documents/{id}/chunks?page=0&size=20`** (RF9)

- `PagedModel<ChunkResponse>` (o mesmo formato do `GET /v1/documents`),
  ordenado por `chunk_index`. `ChunkResponse(index, content, pageStart,
  pageEnd)`, sem o vetor.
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
  fatia 1). `topK` ausente → `default-top-k`; menor que 1 ou maior que
  `max-top-k` → `400`, dizendo o máximo.
- `SemanticSearchService`: embedding da pergunta (`QUERY`), depois
  `ChunkQueryService.findSimilar(vetor, modelo, k)`.
- A pergunta é uma requisição só e não espera o limitador: provedor com
  `429` → `503` com `Retry-After`; cota do dia esgotada → `503` dizendo
  isso. Busca não deve prender a requisição por um minuto.
- `score` = similaridade de cosseno (1 = mesmo sentido). Sem limiar de
  corte nesta fatia: a fatia 3 decide (arquitetura §6).

## 13. Testes

| Critério | Tipo | Como |
| --- | --- | --- |
| A1, A2 | Integração | Upload da política de viagens (PDF e DOCX) pela API; espera `INDEXED`; confere quantidade, ordem, página (só PDF), dimensão e `embedding_model = fake`. |
| A3, A4 | Integração | Fixture `blank.pdf` (página sem texto) e o ZIP com nome `.docx`; `FAILED` em menos de 4 s (sem os retries do error handler, como na fatia 1). |
| A5 | Integração | Indexa, devolve o documento pra `PROCESSING` à mão e publica o evento de novo: mesma quantidade de trechos, mesmos ids. |
| A6 | Integração | `ChunkWriter` com falha injetada no meio do insert (dublê do repositório que lança no 2º lote): nenhum trecho, documento não `INDEXED`. |
| A7, A10 | Integração | `@TestConfiguration` troca o `EmbeddingIntegration` por um dublê roteirizado: `429` por minuto duas vezes e depois responde → `INDEXED`; `429` de cota do dia → `FAILED` com a mensagem, uma chamada só. Espera do `429` configurada pra milissegundos no teste. |
| A7, A10 (adaptador) | Fatia HTTP | `@RestClientTest` do `GeminiEmbeddingIntegration` com `MockRestServiceServer` e o corpo de `429` guardado na T001: traduz cota por minuto, cota por dia, `5xx`, `401`; confere cabeçalho da chave, prefixos e um `content` por texto. |
| A8 | Unitário | `TextChunker`: alvo, sobreposição, parágrafo preservado, frase gigante, página de início e fim, texto curto, texto vazio. |
| A9 | Unitário | `FakeEmbeddingIntegration`. |
| A11 | Integração + `@WebMvcTest` | Trechos em ordem e sem vetor; `404`; documento não indexado → vazio. |
| A12 | Integração | Busca com o texto exato de um trecho da política: ele em primeiro com score ~1; trecho de documento em `PROCESSING` (inserido à mão) nunca aparece; `query` vazia → `400`; `topK` acima do máximo → `400`. |
| — | Unitário | `EmbeddingRateLimiter` com `Clock` controlado: espera quando a janela enche (requisições e tokens), libera quando sai da janela. |

- **Fixtures novas** em `src/test/resources/fixtures/`:
  `travel-policy.pdf` e `travel-policy.docx` (política de viagens
  fictícia, 3 a 4 páginas), `blank.pdf` (uma página sem texto) e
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
| T3 Embeddings | T301 interface + fake + seleção por chave (A9, RNF2); T302 limitador; T303 `EmbeddingService` (lote, espera, erros); T304 adaptador Gemini (`@RestClientTest`). |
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
  gera tudo de novo). Se o lote contar como uma requisição (T001), isso
  deixa de pesar.
- Resultado da T001: _(preenchido na T001)_.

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
