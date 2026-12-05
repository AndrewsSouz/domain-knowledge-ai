# Roadmap

Cada fatia termina em algo que roda ponta a ponta e vira um MINOR. Testes,
`docker compose`, ADRs e README andam junto desde a fatia 1.

| Fatia | Spec | Versão | Entrega | Status |
| --- | --- | --- | --- | --- |
| 1. Ingestão | 001 | 0.1.0 | Upload → storage S3 → Postgres → Kafka → consumidor muda status. O indexador ainda é um stub que baixa o arquivo e confere o hash. | entregue |
| 2. Indexação | 002 | 0.2.0 | Extração (Tika), chunking, embeddings, pgvector, `INDEXED`, respeitando o limite do provedor (espera no 429). Consulta dos trechos de um documento e busca semântica sem LLM (`POST /v1/search`). | entregue |
| 3. Consulta RAG | 003 | 0.3.0 | Pergunta → trechos → LLM → resposta com fontes. Primeira versão demonstrável. | entregue |
| 4. Segurança e resiliência | 004 | 0.4.0 | Autenticação, permissão por documento e nos chunks, outbox, retry/DLQ, reprocessar `FAILED` sem reenviar o arquivo (endpoint ou automático), nova versão de documento. | — |
| 5. Acabamento | 005 | 0.5.0 → 1.0.0 | Métricas e tracing, avaliação da qualidade das respostas, análise de dependências (OWASP) e qualidade (Sonar), README final. | — |

## Decisões por fatia

- **Provedor de IA:** o `gemini-embedding-2` com 768 dimensões, chamado
  direto pela API (fatia 2, ADR 0007); o LLM pelo `ChatClient` do Spring
  AI, com Gemini Flash ou Groq escolhido por variável (fatia 3, ADR 0009).
- **Fatia 2:** tabela própria de trechos com JDBC, sem o `VectorStore` do
  Spring AI (ADR 0008).
- **Fatia 3:** top-k 5 e limiar de similaridade 0,65, calibrado nas regras
  completas.
- **Fatia 4:** como autenticar (JWT simples ou Keycloak no compose).

## Backlog

- Expor a busca como servidor MCP, pra que um assistente com ferramentas
  use esta base como uma delas (o assistente decide quando consultar os
  documentos e quando consultar outro sistema).
- Busca híbrida (texto + vetor) e reranking.
- OCR pra PDF escaneado.
- Retomar a indexação de onde parou (hoje, uma queda no meio gera todos os
  embeddings de novo).
- Página web simples pra upload e pergunta.
- Resposta em streaming (SSE).
- Cache de embedding de pergunta repetida.
- Deploy em nuvem com custo zero.
- TXT e Markdown como tipos aceitos.
- Trocar o modelo de embedding sem reenviar os arquivos: comando que
  reindexa todos os documentos. Vetores de modelos diferentes não se
  comparam; hoje a troca é segura (a busca filtra pelo modelo), mas os
  documentos antigos somem da busca até serem enviados de novo.
