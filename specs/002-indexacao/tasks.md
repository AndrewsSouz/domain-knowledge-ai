# Tasks — Fatia 2, indexação (spec 002)

`[ ]` pendente, `[~]` em andamento, `[x]` concluída (com o hash do commit),
`[-]` cancelada. Task com critério A fecha quando o teste passa no
`./gradlew build`; task com critério D fecha quando o roteiro manual é
executado e confirmado.

## T0 — Preparação

Fim do bloco: números do provedor medidos, dependências no build, fixtures
versionadas.

- [x] T001 (3e5e6c7) Medição com o Gemini (plan §3), com a `GEMINI_API_KEY` do
  `.env`: dois lotes de 60 textos no mesmo minuto (o lote conta como uma
  requisição?), corpo do `429` guardado, prefixo e `outputDimensionality:
  768` conferidos. Script fora do repositório. Resultado no plan §15;
  `batch-size` fixado no plan §11. Corpos de resposta reais (sem a chave)
  guardados em `src/test/resources/gemini/` pros testes do adaptador.
  *Feita em 30/11/2026: cada trecho do lote conta como uma requisição;
  vetores de 768 já normalizados; `429` sem `Retry-After`, tempo no
  `RetryInfo`; chave inválida volta `400`. Tamanho máximo do lote não
  medido (irrelevante: o limite por minuto barra antes).*
- [x] T002 (2c9a5ef) `tika-bom` por `mavenBom`, módulos de parser de PDF e DOCX
  (nomes conferidos no Tika 4.2.0), `GEMINI_API_KEY` no `.env.example`,
  propriedades do plan §11 em records com `@ConfigurationProperties`.
  `./gradlew build` verde. *Com o módulo do Office, a detecção da fatia 1
  passa a abrir o pacote: DOCX sem extensão ou renomeado pra `.pdf` é
  aceito como DOCX (antes, recusado); ZIP qualquer chamado `.docx`
  continua passando e falha na extração (A4). Chave forçada vazia nos
  testes pelo `build.gradle` (RNF1), já que o `.env` agora tem uma.*
- [x] T003 (40e1b79) Fixtures (plan §13): texto da política de viagens em
  `scripts/fixtures/travel-policy.md`, `generate_fixtures.py` (reportlab
  5.1.0 + python-docx 1.2.0, `uv run --with`), gerando
  `travel-policy.pdf`, `travel-policy.docx`, `blank.pdf` e
  `not-a-docx.docx` em `src/test/resources/fixtures/`. *Conferido com o
  Tika 4.2.0: PDF de 4 páginas e DOCX com ~7.300 caracteres extraídos;
  `blank.pdf` sem texto; `not-a-docx.docx` detectado como DOCX pelo nome,
  vazio no `AutoDetectParser` e com `TikaException` no `OOXMLParser`
  (parser escolhido pelo tipo, plan §5).*

## T1 — Banco

- [x] T101 (a9d509a) Migration `V2__create_chunk.sql` (extensão `vector`, tabela
  `chunk`, unique, HNSW), `NewChunk`, `ChunkRepository` com `JdbcTemplate`:
  inserir em lote, apagar por documento e versão, página por documento,
  busca por similaridade com `JOIN` em `document`. Teste de integração do
  repositório (inclui o `on delete cascade` e o filtro de status e modelo).
  *Leitura por `Chunk` (sem o vetor) e busca por `SimilarChunk`; 11 testes,
  inclusive vetor de outra dimensão recusado pelo banco.*

## T2 — Texto

- [x] T201 (bd47b90) `TextExtractor` (Tika, uma seção por página no PDF, limite de
  caracteres), `TextExtractionException`, `NoExtractableTextException`.
  Teste com as fixtures: páginas certas no PDF, seção única no DOCX,
  `blank.pdf` e `not-a-docx.docx` com a exceção certa (base do A3 e A4).
  *Parser pelo tipo do upload (`PDFParser`/`OOXMLParser`); só o `<body>`
  do XHTML conta (o `<head>` traz o título dos metadados, e o `blank.pdf`
  "tinha" o texto `untitled`). Fixture nova `protected.pdf` (senha) no
  script, cobrindo o PDF protegido do RF2. 7 testes.*
- [x] T202 (4d8e3e6) `TextChunker` (plan §7). **A8.** *Mais o conserto de parágrafo
  partido pelo PDF (sem pontuação final + próximo em minúscula = um
  parágrafo só, inclusive na virada de página), visto na 702.19b do
  recorte. Política de viagens: 5 trechos; recorte 702: 18 trechos.
  `TokenEstimator` em `shared.util`. 14 testes.*

## T3 — Embeddings

Fim do bloco: `EmbeddingService` funciona com o fake e com o adaptador do
Gemini em teste, sem rede.

- [x] T301 (37f71c3) `EmbeddingIntegration`, `EmbeddingPurpose`,
  `FakeEmbeddingIntegration`, escolha por chave na configuração com aviso
  no log, `EmbeddingDimensionCheck` na subida (dimensão da coluna no banco
  × `ai.embedding.dimensions`, plan §10). **A9**, RNF2. *No pgvector, o
  `atttypmod` da coluna é a própria dimensão (768), conferido no teste. Até
  a T304, a configuração sobe sempre com o fake. 8 testes.*
- [x] T302 (3e79184) `EmbeddingRateLimiter` (janela de 60 s, requisições e tokens,
  espera interrompível). Teste unitário com `Clock` controlado. *Espera só
  até o gasto antigo necessário sair da janela; pedido maior que o limite
  passa com a janela vazia. `Sleeper` em `shared.util`, bean ao lado do
  `Clock`; `ManualClock` nos testes. 7 testes.*
- [x] T303 (11f839e) `EmbeddingService`: divide em lotes, passa pelo limitador,
  espera e repete no `429` por minuto (até 5), repete `5xx` (2, 4, 8 s),
  sobe o resto. Exceções `EmbeddingException` e filhas. Teste unitário com
  dublê. *Interrupção durante uma espera vira
  `EmbeddingInterruptedException`, fora da hierarquia da
  `EmbeddingException`: desligar a aplicação não pode mandar o documento
  pra `FAILED` (a T401 confere o que o error handler faz com ela).
  `ScriptedEmbeddingIntegration` nos testes, pronto pro A7 e o A10 da
  T401. 11 testes.*
- [x] T304 (581591a) `GeminiEmbeddingIntegration` (`RestClient`, chave no
  cabeçalho, um `content` por texto, prefixo de tarefa, timeouts, tradução
  de erro). Teste HTTP com os corpos guardados na T001. *`MockRestServiceServer`
  sem contexto Spring no lugar do `@RestClientTest` (plan §13). `429` sem
  `RetryInfo` espera 60 s; vetor em número ou dimensão diferente do pedido
  vira `EmbeddingRequestException`. Com a chave, a configuração sobe com o
  Gemini. 15 testes (adaptador e escolha por chave). Chamada real só na
  D1.*

## T4 — Indexação

Fim do bloco: upload termina `INDEXED` com trechos e vetores no banco.

- [x] T401 (827c99c) `EmbeddingIndexer` (substitui o `ChecksumOnlyIndexer`),
  `DocumentIndexer` devolvendo os trechos, `ChunkWriter`
  (`markIndexed` + apagar + inserir numa transação), error handler com as
  novas não retentáveis, `max.poll.records` e `max.poll.interval.ms`.
  **A1, A2, A3, A4, A5, A6, A7, A10.** *Desligamento conferido no código do
  Spring Kafka 4.1.2: o `stop()` não interrompe a thread do listener, só
  espera até 10 s. O `Sleeper` virou `ShutdownAwareSleeper`, que acorda
  toda espera no `ContextClosedEvent` (antes de os containers pararem); a
  `EmbeddingInterruptedException` fica retentável, o back-off sai na hora
  com o container parado e a mensagem volta sem confirmar o offset; o
  `MarkFailedRecoverer` lança de volta em vez de marcar `FAILED`. Dublê
  roteirizado como `@Primary` em todos os testes de integração (um
  contexto só) e limite por minuto alto neles. A6 com vetor de outra
  dimensão no 2º trecho, recusado pelo banco no meio do insert. 16 testes.*
- [x] T402 (f28f973) Log de progresso com o `documentId` (trechos, lotes, tempo,
  esperas por limite). RNF5. *Cada lote pronto (`Lote 7/25 pronto
  (textos: 140/500, tempo: 41 s)`), cada espera do limitador, as do `429`
  (já logadas desde a T303) e um resumo com a contagem e o tempo das
  esperas; o fim do documento com o tempo total. `Clock` no
  `EmbeddingService` (teste com o `ManualClock`); `DurationFormat` em
  `shared.util`. 5 testes.*

## T5 — API

- [x] T501 (bba55f4) `ChunkQueryService`, `ChunkController`
  (`GET /v1/documents/{id}/chunks`), devolvendo o `Chunk` direto. **A11.** *O
  `ChunkQueryService` também expõe o `findSimilar` pra busca da T502.
  Status diferente de `INDEXED` vira página vazia no serviço (o repositório
  não filtra). Integração pelo HTTP, inclusive trecho gravado à mão num
  documento `PROCESSING`, que não aparece. 8 testes.*
- [x] T502 (63e0d15) `query`: `SearchController` (`POST /v1/search`),
  `SearchRequest`, `SearchResult`, `SemanticSearchService`; `400` pra
  `query` vazia e `topK` fora da faixa, `503` com `Retry-After` quando o
  provedor recusa. **A12.** *`EmbeddingService.embedQuery`: uma chamada,
  sem limitador nem repetição. `SearchResult` com a lista de
  `SimilarChunk`. `query` acima de 2.000 caracteres também é `400`
  (pergunta enorme viraria `400` do provedor e `500` aqui). `503` pro
  limite por minuto (com `Retry-After`), cota do dia e provedor fora;
  chave inválida cai no `500` genérico (erro de configuração, não
  passageiro). A12 pelo HTTP, com um documento `PROCESSING` de trecho
  idêntico que não aparece. 16 testes.*

## T6 — Demo e fechamento

- [x] T601 (13ee396) Recorte 702 (comando no plan §15), parte nova do
  `docs/demo.http` (trechos e busca) e README (chave do Gemini, como gerar
  o recorte). *Recorte conferido (9 páginas, 702.1 a 702.22).
  `demo.http` com a parte 3 (upload do recorte, trechos, buscas em
  português e inglês, pedidos inválidos) e a parte 4 (roteiro da D2, com
  as consultas no `psql`), e aviso de cota nas partes 1 e 2, que agora
  indexam de verdade. README com a chave, a tabela da API e o recorte.*
- [x] T602 (13ee396) **D1:** upload do recorte 702 com a chave, progresso no log até
  `INDEXED`, quantidade de trechos (18 na medição da T202), páginas e
  tempo total. *Confirmado em 03/12/2026: primeira chamada real ao Gemini;
  `202` e `INDEXED` em 4 s, "Texto extraído do PDF (páginas: 9, trechos:
  18)", um lote em 1 s, sem espera pelo limite; 18 trechos, páginas 1 a 9,
  a 702.19 nos trechos 12 a 15.*
- [x] T603 (13ee396) **D3:** "como funciona trample?" e outras perguntas no
  `/v1/search` → 702.19 entre os primeiros, à frente de *first strike* e
  *deathtouch*. A 702.19 não cabe num trecho só (plan §7): conferir se os
  dois, o da 702.19a e o da 702.19b, aparecem. *Confirmado em 03/12/2026: "como
  funciona trample?" traz os trechos da 702.19b em 1º e 2º (0,756 e
  0,703), o da 702.19e em diante em 3º e o do título com a 702.19a em 4º;
  first strike e deathtouch fora do top 5. Em inglês, a mesma ordem com
  scores maiores (0,835 no 1º). Perguntas de first strike e deathtouch
  trazem a regra certa em 1º (702.7 com 0,697; 702.2 com 0,730). `query`
  em branco e `topK` 50 → `400`. O `400` da query em branco saía com o
  detail genérico do Spring; corrigido no `670d222`.*
- [x] T604 (13ee396) **D2:** regras completas, aplicação derrubada no meio da
  indexação e subida de novo → `INDEXED` sem trecho duplicado; espera por
  limite e consumidor vivo aparecendo no log. Uma tentativa por dia (cota). *Confirmado em
  04/12/2026. A primeira subida deu 959 trechos: o Tika extraía o sumário
  de marcadores do PDF como texto (~695 mil caracteres na última página),
  corrigido no `47a8de5` (570 trechos). A primeira queda (SIGINT no lote
  11) deixou o documento `PROCESSING` sem trecho e a mensagem de volta, mas
  com um ERROR do cliente Kafka ao fechar, pela marca de interrupção na
  thread; corrigido no `23ecbad`. Segunda queda (depois do lote 5/29): JVM
  fora em 3,1 s, sem ERROR. Subida final: o mesmo evento volta, 29 lotes,
  17 esperas pelo limite (10 min 31 s), nenhum `429` real, `INDEXED` em
  11 min 17 s; 570 trechos com 570 índices distintos. "how does trample
  work?" nas regras completas traz a 702.19 em 1º, 2º e 3º.*
- [x] T605 (f01591c) Revisão de coerência (spec, plan, tasks, roadmap, arquitetura,
  README, CHANGELOG), `VERSION` e Gradle em 0.2.0, spec com
  `implementacao: "0.2.0"` e `congelada`. Tag `v0.2.0`.
