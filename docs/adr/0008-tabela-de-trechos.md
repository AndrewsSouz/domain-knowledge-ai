# ADR 0008 — Tabela própria de trechos com JDBC, sem `VectorStore`

- **Status:** aceito
- **Data:** 2026-11-30
- **Spec:** 002-indexacao §5 e §7, item 2
- **Substitui:** 0003, só no ponto `VectorDbIntegration` (interface própria
  pro banco vetorial); o resto do 0003 (pgvector no mesmo Postgres,
  transação conjunta) continua valendo.

## Contexto

Os trechos com os embeddings vão pro pgvector (ADR 0003). Falta decidir
quem cuida da tabela: o `VectorStore` do Spring AI, que cria e consulta uma
tabela genérica (id, conteúdo, metadados em JSON, vetor), ou uma tabela
desenhada pelo projeto.

O que os trechos precisam: pertencer a um documento e sumir com ele; saber
de que página vieram, pra resposta citar a fonte (fatia 3); ficar invisíveis
até o documento inteiro estar `INDEXED`, gravados na mesma transação que
muda o status (ADR 0003); e, na fatia 4, respeitar a permissão de cada
documento.

## Decisão

Tabela `chunk` própria, criada pelo Flyway e acessada com `JdbcTemplate`:
chave estrangeira pro `document` com `on delete cascade`, página de início
e fim em colunas, versão do documento, modelo do embedding, e índice HNSW
por distância de cosseno. A busca filtra o status do documento com `JOIN`.

Sem interface na frente (o `VectorDbIntegration` que o ADR 0003 previa): o
`ChunkRepository` é uma classe concreta, como o `DocumentRepository`. A
tabela de trechos depende de `JOIN` com `document` e da transação do
`INDEXED`, coisas que só existem porque os vetores estão no mesmo Postgres;
uma interface que escondesse isso prometeria uma troca de banco que não sai
de graça.

## Alternativas consideradas

- **`VectorStore` do Spring AI:** pouco código, mas a página e o documento
  viram chaves dentro de um JSON sem integridade referencial; o schema é
  criado pela biblioteca, fora do Flyway; a escrita dos trechos não entra
  com naturalidade na mesma transação do `INDEXED`; e o filtro de permissão
  vira expressão de metadado em vez de `JOIN`.
- **JPA para os trechos:** o Hibernate não tem o tipo `vector` sem
  biblioteca extra, e inserir centenas de linhas por documento rende mais
  com `batchUpdate` do que entidade por entidade.

## Consequências

- Integridade no banco: trecho sem documento não existe, e apagar o
  documento apaga os trechos.
- A gravação dos trechos e o `INDEXED` são uma transação só.
- Permissão por documento (fatia 4) vira um `JOIN` a mais na busca.
- O SQL da busca é escrito à mão, com o operador `<=>` e o cast pra `vector`.
- Trocar o pgvector por um banco vetorial dedicado deixa de ser trocar uma
  implementação: muda o repositório, a transação e o filtro de permissão.
- A dimensão está no tipo da coluna (`vector(768)`): trocar de dimensão é
  migration nova e reindexação.
