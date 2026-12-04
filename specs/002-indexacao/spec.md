---
id: "002"
slug: indexacao
titulo: "Fatia 2 — Indexação"
versao: "0.2.2"
status: congelada
criada_em: 2026-11-23
revisada_em: 2026-12-04
implementacao: "0.2.0"
---

> Escopo da fatia 2 do `docs/roadmap.md`. Alterações de escopo sobem a versão
> deste arquivo e entram no `CHANGELOG.md`. Arquitetura em
> `docs/arquitetura.md`; decisões em `docs/adr/`.

# Fatia 2 — Indexação

## 1. Objetivo

Trocar o indexador stub da fatia 1 (`ChecksumOnlyIndexer`) pela indexação de
verdade, sem mexer no upload nem no ciclo de vida: o consumidor baixa o
original, **extrai o texto**, **quebra em trechos**, **gera um embedding** de
cada trecho e **grava os trechos com os vetores** no pgvector. No fim, o
documento fica `INDEXED` e os trechos estão prontos pra busca da fatia 3.

Termos usados daqui pra frente:

- **Trecho (*chunk*):** pedaço do texto do documento, do tamanho de alguns
  parágrafos. A busca devolve trechos, não documentos inteiros: o LLM da
  fatia 3 recebe só o que interessa à pergunta.
- **Sobreposição (*overlap*):** o fim de um trecho se repete no começo do
  seguinte, pra uma ideia cortada no meio não se perder.
- **Embedding:** lista de números (vetor) que representa o sentido de um
  texto. Textos de sentido parecido geram vetores próximos.
- **Dimensão:** quantos números o vetor tem (768, 1536...).
- **Similaridade de cosseno:** mede o quanto dois vetores apontam pra mesma
  direção (1 = mesmo sentido). É a régua da busca.
- **Top-k:** os *k* trechos mais parecidos com a pergunta.

## 2. Fora do escopo

Pergunta e resposta com LLM (fatia 3), autenticação e permissão (fatia 4),
OCR de PDF escaneado, nova versão de documento, reprocessar sem reenviar o
arquivo (fatia 4), busca híbrida e reranking (backlog).

## 3. Requisitos funcionais

**RF1 — Extração.** O texto do PDF e do DOCX é extraído com o Apache Tika.
No PDF, cada trecho guarda a página (ou o intervalo de páginas) de onde
veio, pra a fatia 3 citar a fonte. No DOCX não há página; vale a posição do
trecho no documento.

**RF2 — Documento sem texto.** PDF sem texto extraível (escaneado), protegido
por senha, ou arquivo corrompido (um ZIP qualquer com nome `.docx` passa pela
detecção da fatia 1 e só falha aqui) → `FAILED` com a mensagem, sem retentar.

**RF3 — Trechos.** O texto é quebrado em trechos de tamanho alvo e
sobreposição configuráveis, respeitando parágrafos sempre que possível (não
corta no meio da frase se der pra evitar). Cada trecho tem um índice
(0, 1, 2...) na ordem do documento. A divisão é genérica: não conhece a
estrutura das Comprehensive Rules. Os números das regras (`702.19b`) ficam
no texto do trecho e chegam ao LLM assim.

**RF4 — Embeddings.** Cada trecho vira um vetor pelo provedor configurado
(`EmbeddingIntegration`, ADR 0006): o real (Gemini) com chave, o fake
determinístico sem chave. O documento e a pergunta são marcados de forma
diferente no pedido ao provedor (o modelo gera vetores melhores sabendo se
o texto é um trecho a ser achado ou uma pergunta).

**RF5 — Gravação e visibilidade.** Os trechos de um documento só ficam
visíveis pra busca quando o documento inteiro estiver `INDEXED`: nunca meio
documento. Gravar os trechos e marcar `INDEXED` acontece na mesma transação
(ADR 0003).

**RF6 — Idempotência.** Reprocessar o mesmo documento (mensagem reentregue,
aplicação que caiu no meio, `FAILED` reenviado) não duplica trecho: o
resultado final é o mesmo de um processamento só.

**RF7 — Limite do provedor.** O plano gratuito do Gemini limita requisições
e tokens (medido em 23/11/2026 no projeto de desenvolvimento, modelo de
embedding: 100 requisições e 30 mil tokens por minuto, 1.000 requisições
por dia). A indexação respeita os limites por minuto configurados em vez de
estourar e falhar, e uma resposta `429` (limite atingido) espera e tenta de
novo, sem virar `FAILED` na primeira vez. Esgotada a cota do dia, o
documento vai pra `FAILED` com uma mensagem que diga isso (reenviar no dia
seguinte), em vez de ficar tentando por horas.

**RF8 — Documento longo.** Indexar um documento grande leva minutos (as
Comprehensive Rules, ~250 mil tokens, levam pelo menos ~9 min no plano
gratuito). Durante esse tempo o consumidor do Kafka não pode ser
considerado morto pelo grupo, senão a mensagem é entregue de novo pra
outro consumidor e o documento é processado duas vezes em paralelo.

**RF9 — Consulta dos trechos.** `GET /v1/documents/{id}/chunks?page=&size=`
paginado, na ordem do documento: índice, texto e página de cada trecho, sem
o vetor. Documento inexistente → `404`; documento ainda não `INDEXED` →
lista vazia.

**RF10 — Busca semântica sem LLM.** `POST /v1/search` com `query` (texto) e
`topK` (opcional, padrão e máximo configuráveis). A pergunta vira embedding
(marcada como pergunta, RF4), e a resposta traz os *k* trechos mais
parecidos de documentos `INDEXED`, do mais pro menos parecido, cada um com o
texto, a página, o documento de origem (id e título) e o score de
similaridade. `query` vazia ou com mais de 2.000 caracteres → `400` (é uma
pergunta, não um documento; acima disso o provedor recusaria). Sem nenhum
documento indexado → lista vazia. Trazido do backlog: a fatia 3 reaproveita esta busca e só acrescenta
o LLM.

## 4. Requisitos não funcionais

- **RNF1** Nenhum teste chama o Gemini; o `./gradlew build` continua sem
  rede externa e sem chave (ADR 0006).
- **RNF2** Sem chave, a aplicação sobe com o embedding fake e avisa no log.
- **RNF3** Os trechos guardam qual modelo e qual dimensão geraram o vetor.
  Vetores de modelos diferentes não se comparam: a busca só usa os do
  modelo configurado, e trocar de modelo exige reindexar.
- **RNF4** Schema só por Flyway (migration V2, com a extensão `vector`).
- **RNF5** Log do progresso da indexação com o `documentId` (MDC da
  fatia 1): quantos trechos, quanto tempo, quantas esperas por limite.
- **RNF6** A chave do provedor vem do `.env` (`.env.example` com a variável
  vazia); nunca no repositório.

## 5. Modelo de dados (rascunho; o plan fecha)

Tabela própria de trechos (decisão proposta no §7, item 2): `id`, `document_id` (chave
estrangeira pro `document`, apagando os trechos junto), `document_version`,
`chunk_index`, `content`, `page_start`/`page_end` (nulos no DOCX),
`embedding` (`vector` com a dimensão do modelo), `embedding_model`,
`created_at`. Único em (`document_id`, `document_version`, `chunk_index`).

## 6. Critérios de aceite

Automáticos (viram teste). Os testes usam o embedding fake, então a cota do
provedor não pesa neles. As fixtures de uma página da fatia 1 não bastam pra
testar trechos, sobreposição e página; esta fatia acrescenta um documento
corporativo fictício, escrito pelo projeto (sem texto de terceiros): uma
política de viagens de uma empresa inventada, com 3 a 4 páginas
(~1.200 palavras) e seções de assunto bem distinto (reembolso, hospedagem,
adiantamento), em PDF e DOCX gerados por script a partir de um texto
versionado (o plan registra como), e versionados em
`src/test/resources/fixtures/`.

- **A1** Upload da política de viagens em PDF → em até 10 s, `INDEXED` e
  vários trechos gravados, na ordem, com o texto da fixture, a página certa
  de cada um e vetor da dimensão configurada.
- **A2** O mesmo com a versão DOCX, sem página.
- **A3** PDF sem texto (fixture nova, só imagem ou em branco) → `FAILED`
  com a mensagem, sem retentativa.
- **A4** ZIP com nome `.docx` → `FAILED` na extração, sem retentativa.
- **A5** Documento processado duas vezes (evento reentregue em
  `PROCESSING`) → mesma quantidade de trechos, sem duplicata.
- **A6** Falha no meio da gravação → nenhum trecho visível e o documento
  não fica `INDEXED`.
- **A7** Provedor responde `429` duas vezes e depois responde → `INDEXED`
  (provedor simulado no teste).
- **A8** Divisão em trechos (unitário): tamanho alvo, sobreposição,
  parágrafo preservado, texto curto vira um trecho só, texto vazio nenhum.
- **A9** Embedding fake: mesmo texto, mesmo vetor; textos diferentes,
  vetores diferentes; dimensão configurada.
- **A10** Cota do dia esgotada (provedor simulado) → `FAILED` com a
  mensagem de cota, sem ficar retentando.
- **A11** `GET /v1/documents/{id}/chunks` de documento indexado → trechos
  na ordem, sem vetor; id inexistente → `404`.
- **A12** `POST /v1/search` com o texto exato de um trecho da política de
  viagens (embedding fake) → esse trecho em primeiro; trechos de documento que não está `INDEXED`
  nunca aparecem; `query` vazia → `400`.

Demo (roteiro manual, com chave do Gemini). Duas versões do corpus, ambas
fora do repositório (`docs/corpus/`):

- **Recorte 702:** as páginas das regras 702.1 a 702.22 (habilidades de
  palavra-chave: *flying*, *deathtouch*, *trample*...), recortadas do PDF
  completo; o plan registra o comando. ~4.500 palavras, ~7 mil tokens,
  18 trechos: indexa em menos de um minuto e cabe dezenas de vezes na cota
  diária, então dá pra repetir à vontade.
- **Regras completas:** ~250 mil tokens, ~500 trechos, ≥ ~9 min e cerca de
  metade da cota diária por indexação (RF7). Só onde o tamanho é o que se
  quer mostrar.

- **D1** Upload do recorte 702 em PDF → acompanhar o progresso no log até
  `INDEXED`, conferir a quantidade de trechos, as páginas e o tempo total.
- **D2** Upload das regras completas e derrubar a aplicação no meio da
  indexação; subir de novo → termina `INDEXED` sem trecho duplicado. Mostra
  também a espera pelo limite por minuto (RF7) e o consumidor vivo durante
  minutos (RF8). Gasta cerca de metade da cota do dia: tentar uma vez por
  dia.
- **D3** Perguntas sobre o recorte 702 no `/v1/search` (ex.: "como funciona
  trample?") → a regra certa (`702.19`) entre os primeiros trechos, à frente
  das outras palavras-chave de combate (*first strike*, *deathtouch*).

## 7. Decisões propostas (o plan detalha)

1. **Modelo `gemini-embedding-2` com 768 dimensões.** Estável (abril de
   2026), até 8.192 tokens por texto. 768 fica abaixo do limite de 2000
   dimensões do índice HNSW do pgvector, ocupa metade do espaço de 1536 e,
   pela tabela da própria documentação, perde quase nada de qualidade
   (67,99 contra 68,17 no MTEB). Alternativa: `gemini-embedding-001`
   (só texto, 2.048 tokens, normalização manual). Vira ADR no plan.
2. **Tabela própria com JDBC**, não o `VectorStore` do Spring AI: chave
   estrangeira pro `document`, página do trecho em coluna, filtro de
   permissão da fatia 4 como `JOIN`. Vira ADR no plan.
3. **Plano gratuito no desenvolvimento.** No plano gratuito, o Google pode
   usar o conteúdo enviado pra melhorar os produtos dele; o corpus da demo é
   público, então não pesa. Num uso corporativo de verdade, o plano pago
   (onde isso não acontece) seria obrigatório. Registrado no ADR do modelo.
4. **Tudo ou nada por documento.** Os vetores do documento inteiro são
   gerados antes e gravados numa transação só, junto com o `INDEXED`
   (ADR 0003). Custo: se a aplicação cair no minuto 7 de 8, o
   reprocessamento gera os embeddings de novo. Retomar de onde parou fica
   pro backlog.

5. **Busca semântica e consulta de trechos nesta fatia** (RF9, RF10): sem
   elas, a demo só mostraria que os vetores existem, não que funcionam.
6. **Trecho de ~500 tokens com ~50 de sobreposição.** Pras regras, dá algo
   como 500 trechos, ou seja, ~500 requisições se cada trecho for uma: metade
   da cota diária. Trechos menores achariam regras mais específicas, mas não
   cabem na cota. O plan fixa o número depois de um teste com o corpus.

## 8. Em aberto (respondido no plan §1)

1. **O envio em lote conta como uma requisição?** A API aceita vários
   trechos num pedido só (cada um no seu `Content`). Se a cota contar o
   pedido e não os trechos, a indexação das regras cai de ~500 pra ~5
   requisições e a cota diária deixa de ser problema. A documentação não
   diz; o plan mede com uma chamada de verdade.
2. **Como manter o consumidor vivo durante minutos de indexação** (RF8):
   aumentar o intervalo máximo entre buscas do consumidor, ou outra forma.
