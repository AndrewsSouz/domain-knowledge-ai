# ADR 0010 — Recuperação (`retrieval`) separada da resposta pelo LLM (`chat`)

- **Status:** aceito
- **Data:** 2026-12-04
- **Spec:** 003-consulta (RF2 a RF4), sem mudança de comportamento
- **Substitui:** 0002 em dois pontos: a lista de domínios (`query` vira
  `retrieval` e `chat`) e a consequência "os limites entre pacotes são
  convenção", que desde a 0.3.0 o `ArchitectureTest` confere no build. O
  resto do 0002 continua valendo.

## Contexto

A consulta tem duas etapas com naturezas diferentes:

- **Recuperação** (*retrieval*): a pergunta vira embedding, o banco devolve
  os trechos mais parecidos e o limiar de similaridade corta os que não têm
  a ver. Não usa LLM, dá o mesmo resultado pra mesma pergunta e já serve
  sozinha (`POST /v1/search`).
- **Resposta**: prompt, LLM, saída estruturada e citações
  (`POST /v1/questions`). Depende da recuperação; o contrário não.

As duas estavam no mesmo domínio, `query`, e a mistura já aparecia no
código: o serviço de perguntas chamava o embedding e a consulta de trechos
direto, refazendo a recuperação em vez de pedi-la.

## Decisão

- O domínio `query` se divide em dois:
  - **`retrieval`**, sem LLM: o `POST /v1/search` e o `RetrievalService`,
    que devolve o top-k completo (com score) ou só os trechos relevantes
    (acima do limiar). O top-k e o limiar ficam aqui, porque decidir o que
    é relevante faz parte da recuperação.
  - **`chat`**, com LLM: o `POST /v1/questions`, o prompt, a saída
    estruturada e as citações. Pede os trechos relevantes ao `retrieval`
    sem saber como foram achados.
- Regras no `ArchitectureTest`:
  - `retrieval` não depende de `chat`;
  - só `chat` e `infrastructure/ai` usam o `ChatClient` do Spring AI;
  - `chat` chega aos trechos só pelo `retrieval`: não usa o serviço de
    embedding nem os serviços e repositórios do `indexing` (o record do
    trecho, `SimilarChunk`, é só dado e passa de um domínio pro outro).
- As propriedades acompanham o domínio: `search.default-top-k`,
  `search.max-top-k` e `question.similarity-threshold` viram
  `retrieval.default-top-k`, `retrieval.max-top-k` e
  `retrieval.similarity-threshold`. Os contratos HTTP não mudam.

## Alternativas consideradas

- **Manter o `query` com as duas etapas:** funciona, mas a dependência do
  LLM passa a valer pro domínio inteiro, e a recuperação fica duplicada.
  Separar é barato agora e caro depois.
- **Recuperação e resposta em aplicações separadas:** o mesmo argumento do
  ADR 0002. O corte por pacote já deixa a separação pronta, sem dobrar
  deploy e memória.

## Consequências

- A recuperação pode ser testada e calibrada sem nenhum LLM no contexto.
- Mudar o LLM, o prompt ou o formato da resposta não toca no `retrieval`;
  mudar o limiar ou a busca não toca no `chat`.
- Quem rodava a 0.2.0 com `search.*` próprios precisa renomear as
  propriedades; entra no CHANGELOG.
