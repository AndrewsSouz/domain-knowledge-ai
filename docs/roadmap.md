# Roadmap

Cada fatia termina em algo que roda ponta a ponta e vira um MINOR. Testes,
`docker compose`, ADRs e README andam junto desde a fatia 1.

| Fatia | Spec | Versão | Entrega | Status |
| --- | --- | --- | --- | --- |
| 1. Ingestão | 001 | 0.1.0 | Upload → storage S3 → Postgres → Kafka → consumidor muda status. O indexador ainda é um stub que baixa o arquivo e confere o hash. | entregue |
| 2. Indexação | 002 | 0.2.0 | Extração (Tika), chunking, embeddings, pgvector, `INDEXED`, respeitando o limite do provedor (espera no 429). Consulta dos trechos de um documento e busca semântica sem LLM (`POST /v1/search`). | entregue |
| 3. Consulta RAG | 003 | 0.3.0 | Pergunta → trechos → LLM → resposta com fontes. Primeira versão demonstrável. | entregue |
| 4. Permissão na recuperação | 004 | 0.4.0 | Cada documento diz quais grupos podem lê-lo. Quem chama é identificado pelo gateway na frente da aplicação (cabeçalho), e a busca, a pergunta e a leitura de documentos só enxergam o que essa pessoa pode ler. O filtro fica na consulta vetorial, antes do top-k e do LLM. | entregue |
| 5. Conversa | 005 | 0.5.0 | Perguntas em sequência numa conversa: o histórico fica guardado, e a pergunta de continuação ("e se ela também tiver first strike?") é reescrita com o histórico antes da busca. | entregue |
| 6. Resiliência da indexação | 006 | 0.6.0 | Outbox entre o banco e o Kafka (o upload não depende do Kafka no ar) e reprocessar `FAILED` sem reenviar o arquivo. | entregue |
| 7. Acabamento | 007 | 0.7.0 → 1.0.0 | Em quatro blocos, cada um uma versão: revisão de todo o código pelas boas práticas (0.7.0); métricas, tracing e um painel num perfil opcional do compose (0.8.0); avaliação da qualidade das respostas com um conjunto de perguntas (0.9.0); CI com análise de dependências (OWASP) e qualidade (Sonar), e o README final (1.0.0). | entregue |

## Decisões por fatia

- **Provedor de IA:** o `gemini-embedding-2` com 768 dimensões, chamado
  direto pela API (fatia 2, ADR 0007); o LLM pelo `ChatClient` do Spring
  AI, com Gemini Flash ou Groq escolhido por variável (fatia 3, ADR 0009).
- **Fatia 2:** tabela própria de trechos com JDBC, sem o `VectorStore` do
  Spring AI (ADR 0008).
- **Fatia 3:** top-k 5 e limiar de similaridade 0,65, calibrado nas regras
  completas.
- **Fatia 4:** a aplicação não autentica: confia na identidade e nos
  grupos que o gateway põe no cabeçalho, e por isso só pode ser exposta
  atrás dele (ADR 0011). O filtro usa a busca iterativa do pgvector, pra
  que o índice HNSW complete o top-k entre os trechos permitidos. Autenticação, cadastro de usuários e
  limite de requisições por usuário são do gateway e do serviço de
  identidade, fora deste projeto.
- **Fatia 5:** histórico no MongoDB (ADR 0012), numa memória de
  conversa própria, com dono, fontes e pergunta reescrita; as últimas 10
  mensagens entram na reescrita da pergunta e na resposta. A resposta em
  streaming continua no backlog.
- **Fatia 6:** outbox no Postgres com um publicador por polling dentro da
  aplicação, a cada 2 s, sem CDC (ADR 0013); o documento só vira `QUEUED`
  quando o evento é publicado, e todo `RECEIVED` tem o evento no outbox;
  reprocesso só pelo dono, um documento por vez. DLQ, tentativas sem
  bloquear a partição, nova versão de documento e o outbox acordado no
  commit vão pro backlog.
- **Fatia 7:** a revisão do código vira achados por severidade, e o que dá
  pra conferir no build vira regra do ArchUnit; métricas pelo Micrometer e
  traces pelo OpenTelemetry, com o contexto do trace guardado no evento do
  outbox; Prometheus, Grafana e Jaeger só no perfil `observability` do
  compose. A avaliação é determinística (regra esperada no trecho,
  citação, recusa), sem LLM como juiz, e roda pela API fora do build. CI
  no GitHub Actions com o OWASP Dependency-Check e o SonarCloud.

## Limitações conhecidas

- **A avaliação confere a citação, não o conteúdo.** Uma resposta que cita
  a regra certa e erra um detalhe conta como acerto; a linha de base achou
  uma assim, lendo as respostas. Um juiz que confira cada afirmação contra
  as fontes está no backlog.
- **Trecho repetido ocupa vagas do top-k.** O mesmo arquivo enviado por duas
  pessoas aparece duas vezes na busca e pode tirar dos 5 o trecho que
  completaria a resposta.
- **A aplicação confia no gateway.** Ela não autentica: exposta sem o
  gateway na frente, qualquer um forjaria `X-User-Id`. O `/actuator` fica
  na porta da API; num deploy de verdade, iria pra uma porta própria.
- **Indexação sem retomada nem fila de erro.** Uma queda no meio gera os
  embeddings de novo; a mensagem que falha 3 vezes leva o documento pra
  `FAILED`, sem DLQ. O outbox publica por polling (até 2 s de espera).
- **Só PDF com texto e DOCX.** PDF escaneado precisaria de OCR.
- **Trocar o modelo de embedding pede reenviar os documentos.** Vetores de
  modelos diferentes não se comparam, e a busca filtra pelo modelo.
- **Plano gratuito dos provedores.** As regras completas gastam metade da
  cota diária de embedding; no plano gratuito, o Google pode usar o
  conteúdo enviado. Um uso corporativo pediria o plano pago.

O que ficou pra depois está no backlog, abaixo.

## Backlog

- Expor a busca como servidor MCP, pra que um assistente com ferramentas
  use esta base como uma delas (o assistente decide quando consultar os
  documentos e quando consultar outro sistema).
- Busca híbrida (texto + vetor) e reranking.
- Trechos de texto igual em documentos diferentes contando uma vez só no
  top-k: buscar mais candidatos e descartar os repetidos antes de cortar.
  O mesmo arquivo enviado por duas pessoas (o duplicado só é detectado
  pelo dono) ocupa várias vagas com o mesmo parágrafo e expulsa o trecho
  que completaria a resposta. Visto na D1 da fatia 7: com o recorte 702
  indexado três vezes, quatro das cinco vagas da continuação "e se ela
  também tiver first strike?" eram o mesmo parágrafo de trample, e o LLM
  respondeu que os trechos não bastavam.
- Juiz da avaliação: um segundo LLM conferindo cada afirmação da resposta
  contra as fontes que ela cita. A avaliação de hoje confere se a resposta
  cita a regra certa, não se diz o que a regra diz; a linha de base
  (`docs/avaliacao.md`) achou uma resposta que cita a fonte certa e afirma
  o contrário dela.
- OCR pra PDF escaneado.
- Novas tentativas sem bloquear a partição (tópicos de espera) e DLQ pra
  mensagem que esgota as tentativas. Hoje são 3 tentativas na própria
  partição, e o documento vai pra `FAILED`. Junto, tirar do outbox o evento
  que falha sempre, pra ele não segurar os de trás.
- Nova versão de documento: o mesmo documento (id e permissões) com um
  arquivo novo, a busca usando a versão anterior até a nova ficar
  indexada.
- Outbox com gatilho: acordar o publicador logo depois do commit do
  upload (latência quase zero), deixando o polling lento só como rede de
  segurança pro que o gatilho perder.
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
