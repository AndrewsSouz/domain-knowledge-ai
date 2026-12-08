# Changelog

Formato baseado em [Keep a Changelog](https://keepachangelog.com/pt-BR/1.1.0/);
versão em `VERSION`. Organização do projeto em `docs/sdd.md`.

## [Unreleased]

## [1.0.2] - 2026-12-07

### Alterado

- Diagrama de arquitetura do README redesenhado: blocos da API síncrona e
  da indexação assíncrona, cores por papel (serviço, armazenamento,
  provedor de IA) legíveis nos temas claro e escuro, e o caminho do
  documento e o da pergunta em cores separadas, sem setas cruzando.
- Exemplo de pergunta do README trocado por prints: a resposta com as
  fontes à vista e, numa seção que expande, a recusa sem trecho relevante,
  o trace no Jaeger do upload ao `INDEXED` e o painel no Grafana
  (`docs/imagens/`).

## [1.0.1] - 2026-12-06

### Adicionado

- Documentação da API com o springdoc: a spec OpenAPI em `/v3/api-docs` e o
  Swagger UI em `/swagger-ui.html`, abertos como o `/actuator` (o gateway
  só encaminha `/v1/**`). Cada endpoint com resumo, descrição e os status
  de verdade (`202` no upload e no reprocesso, `201` na conversa); os
  cabeçalhos do gateway como esquema de segurança, preenchidos no
  "Authorize". Regra nova no `ArchitectureTest`: as anotações do Swagger só
  nos controllers e na configuração.
- `docs/configuracao.md`: os provedores de IA, a API, a demo, o perfil de
  observabilidade, os testes e a avaliação, que saíram do README.

### Alterado

- README enxuto, pra quem chega: um exemplo de pergunta e resposta, a
  arquitetura, os destaques com os ADRs, como rodar e os links. As
  limitações conhecidas foram pro roadmap, junto do backlog.

## [1.0.0] - 2026-12-06

Fatia 7, bloco 4: CI com a análise de dependências e de qualidade, e o
README final (spec 007, RF14 a RF18). A 1.0.0 fecha as sete fatias do
roadmap.

### Adicionado

- CI no GitHub Actions (`.github/workflows/ci.yml`): build com todos os
  testes a cada push na `main` e a cada pull request, com o relatório da
  cobertura (JaCoCo) e, se falharem, o dos testes.
- Análise no SonarCloud no mesmo job, com a cobertura do build; achados da
  primeira análise no `revisao.md` da spec 007, e os falsos positivos
  ignorados no `build.gradle`, com o motivo.
- OWASP Dependency-Check (`./gradlew dependencyCheckAnalyze`, workflow
  `dependency-check.yml`): a cada push na `main`, em pull request e toda
  semana, falha com vulnerabilidade de CVSS 7 ou mais nas dependências do
  jar; supressões justificadas em `config/dependency-check-suppressions.xml`.
- README pra quem chega ao repositório: o problema, as decisões com os
  ADRs, os números (avaliação, tempos, testes, memória), as limitações
  conhecidas e os badges do CI, do Dependency-Check e do Sonar.

### Alterado

- Spec 007 v0.7.1 (congelada): o CI e o Sonar rodam a cada push na `main`
  e a cada pull request; o push em outra branch roda pelo pull request
  dela.

### Segurança

- Driver do MongoDB de 5.8.1 pra 5.11.1, corrigindo o CVE-2026-18710
  (credencial no log na inicialização), o CVE-2026-88032 e o
  CVE-2026-88033 (criptografia no cliente reativo e GridFS, não usados
  aqui).
- A limpeza do texto extraído era quadrática numa sequência longa de
  espaços sem quebra de linha (80 mil espaços, 34 s): um arquivo enviado
  podia prender a indexação por horas. Agora é uma passada linha a linha.

## [0.9.0] - 2026-12-05

Fatia 7, bloco 3: avaliação da qualidade das respostas (spec 007, RF10 a
RF13).

### Adicionado

- Conjunto de avaliação das respostas (spec 007, RF10): 28 perguntas sobre
  as Comprehensive Rules, em português e em inglês, com a categoria e as
  regras que respondem (14 respondíveis, 4 do mesmo assunto sem resposta,
  4 sem relação, 6 continuações de conversa), e o cálculo das medidas
  (recall@5, MRR, citação, falsos negativos e positivos, p50 e p95). Mora
  no source set `evaluation`, fora do jar; um trecho conta como da regra
  esperada quando um parágrafo dele começa com o número dela.
- `./gradlew evaluate` (spec 007, RF11 a RF13): faz o conjunto à aplicação
  no ar pela API, espera e repete quando o provedor está no limite (`503`
  com `Retry-After`) e escreve o relatório em `build/evaluation/`, com a
  configuração lida do `application.yml` e do `.env`, as medidas por
  categoria e o que voltou em cada pergunta que errou.
- Linha de base em `docs/avaliacao.md`, nas regras completas com o Groq e
  o Gemini: recall@5 de 95%, regra citada em 18 de 20 respostas, nenhum
  falso negativo nem falso positivo, e a análise dos dois erros. Seção da
  avaliação no README; juiz das respostas no backlog.

### Corrigido

- Gabarito da avaliação: as regras que repetem o mesmo texto em outro
  lugar (a 704.5h e a 702.2b, a 702.4b e a 702.7b...) contam todas; antes,
  a citação certa da cópia contava como erro.
- Os testes de tracing falhavam com a exportação OTLP ligada no `.env` e
  sem o Jaeger no ar: a task `test` desliga a exportação.

## [0.8.0] - 2026-12-05

Fatia 7, bloco 2: métricas, traces e o painel num perfil opcional do
compose (spec 007, RF5 a RF9).

### Adicionado

- Traces pelo Micrometer Tracing com o OpenTelemetry (exportação OTLP só
  com `OTEL_EXPORT_ENABLED`) e métricas em `/actuator/prometheus`; o id do
  trace nas linhas de log.
- O trace do upload atravessa o outbox (ADR 0014, aceito): o evento guarda
  o `traceparent` de quem o gravou, e a publicação, o envio e a indexação
  continuam o mesmo trace, mesmo depois de o Kafka voltar.
- Métricas da indexação: documentos por status (`dka.documents`), duração
  por resultado (`dka.indexing`) e por etapa (extração, lote de
  embedding, gravação), espera pelo limite do provedor e o outbox
  (pendentes e idade do mais velho).
- Métricas e spans da pergunta: perguntas por tipo e resultado
  (`dka.questions`, separando "nenhum trecho acima do limiar" de "o LLM
  disse que os trechos não respondem"), a duração do histórico, da
  reescrita, do embedding e da busca, e as recusas do provedor do LLM por
  motivo. As tarefas agendadas não abrem trace.
- Perfil `observability` do compose: Prometheus, Grafana com o painel da
  aplicação (sem login, só leitura) e Jaeger; parte 9 do `docs/demo.http`
  e a seção no README.
- Exemplars: os pontos dos gráficos de duração abrem o trace da medida no
  Jaeger.
- Arquitetura com a seção de observabilidade (o trace pelo outbox, o que
  é medido e o perfil do compose); stack do README com o Micrometer, o
  OpenTelemetry e as ferramentas do perfil.

### Corrigido

- O primeiro aumento de um contador depois da subida (a primeira
  indexação, a primeira pergunta) ficava fora do `rate()` do painel: cada
  série passa a dizer quando nasceu (`_created`), e o Prometheus põe um
  zero nesse instante.
- A leitura das métricas pelo Prometheus e os filtros do Spring Security
  não abrem mais trace nem span.

## [0.7.0] - 2026-12-05

Fatia 7, bloco 1: revisão de todo o código pelas boas práticas (spec 007,
achados em `specs/007-acabamento/revisao.md`).

### Adicionado

- Spec 007 (fatia 7, acabamento), em quatro blocos: revisão do código
  (0.7.0), observabilidade (0.8.0), avaliação das respostas (0.9.0) e CI
  com análise de dependências e de qualidade, e o README final (1.0.0).
  Plan e tasks; ADR 0014 (o trace do upload atravessa o outbox).
- Boas práticas de código (`docs/boas-praticas.md`): as regras de escrita e
  revisão, a ordem de prioridade quando dois princípios brigam e a
  severidade dos achados de revisão.
- Regras novas no `ArchitectureTest`: utilitário só com função pura
  (`final`, construtor privado, membros estáticos), nenhuma classe
  `*Utils` ou `*Helper`, sem injeção por campo, sem `@Transactional` em
  controller, sem `System.out`, `printStackTrace` nem `java.util.logging`.
- `TestCodeArchitectureTest`, com as regras dos testes: sem
  `Thread.sleep` e sem `@MockitoBean` em teste de integração.

### Alterado

- Erro inesperado (`500`): a mensagem passa a ser "Erro inesperado na
  aplicação. Tente de novo; se continuar, avise o suporte."
- Documentação no impessoal, sem primeira pessoa nem nomes; as anotações
  das demos nas tasks no formato "Rodada em ... / Confirmadas em ...".
- Com o Postgres fora, o publicador do outbox avisa com `WARN` uma vez,
  repete no máximo uma vez por minuto e avisa a volta; antes, era um
  `ERROR` com stack trace a cada 2 s.
- Log da limpeza do outbox com a retenção em horas ou dias (`12 h`,
  `7 d`); com menos de um dia, dizia "há mais de 0 dias".
- Correções de clareza da revisão: a cadeia de causas das exceções num
  lugar só (`Causes`), `DocumentIndexer` sem a interface de uma
  implementação só, o que tem estado fora do `util` (papel novo
  `converter`), grupos nulos viram vazios nos records, comentários
  desatualizados e o critério da spec no javadoc dos testes.

### Corrigido

- O teste do desligamento acordando uma espera em andamento podia passar
  pelo caminho errado (espera fixa de 100 ms); agora espera a thread
  dormindo.

## [0.6.0] - 2026-12-05

Fatia 6: resiliência da indexação, o upload sem depender do Kafka no ar
(outbox) e o reprocesso de documento `FAILED` (spec 006).

### Adicionado

- Spec 006 (fatia 6, resiliência da indexação) com plan e tasks; ADR 0013
  (outbox no Postgres, publicado por polling dentro da aplicação).
- Outbox: o evento do upload é gravado no Postgres, na transação do
  documento, e um publicador da aplicação manda pro Kafka a cada 2 s, em
  ordem, esperando a confirmação. Com o Kafka fora, os eventos esperam na
  tabela, o log avisa uma vez por minuto, e saem sozinhos quando ele
  volta. Eventos publicados são apagados depois de 7 dias.
- Documentos que ficaram `RECEIVED` antes do outbox ganham o evento na
  migration e são indexados na próxima subida.
- `POST /v1/documents/{id}/reprocess`: o dono põe um documento `FAILED` na
  fila de novo, com o arquivo que já está no storage (`202`). Quem lê mas
  não enviou recebe `403`, como os documentos sem dono; documento que não
  está `FAILED`, `409`. A mensagem da cota diária do embedding passa a
  sugerir o reprocesso.
- Regra de arquitetura no build: só o outbox usa o `KafkaTemplate`.
- Parte 8 do roteiro da demo: o upload com o Kafka parado e o reprocesso
  de um documento que falhou.

### Alterado

- Upload com o Kafka fora do ar responde `202`, não mais `503`. O upload
  responde com o documento `RECEIVED`; ele vira `QUEUED` quando o evento
  é publicado.
- Reenviar o arquivo de um documento `RECEIVED` responde `200` sem evento
  novo; só o `FAILED` volta pra fila.
- Roadmap: a fatia 6 fica com o outbox e o reprocesso; novas tentativas
  sem bloquear a partição, DLQ, nova versão de documento e o outbox
  acordado no commit (em vez de só o polling) vão pro backlog.

## [0.5.0] - 2026-12-05

Fatia 5: conversa, perguntas em sequência com o histórico guardado e a
pergunta de continuação reescrita antes da busca (spec 005).

### Adicionado

- Spec 005 (fatia 5, conversa) com plan e tasks; ADR 0012 (histórico de
  conversa no MongoDB, numa memória de conversa própria).
- MongoDB no `docker compose` (histórico das conversas), no health e nos
  testes de integração.
- Conversas: `POST /v1/conversations` cria (sem chamar o LLM), `GET` lista
  as da pessoa e lê uma com todas as mensagens; conversa de outra pessoa
  dá `404`. Conversa parada por 30 dias é apagada pelo MongoDB
  (`conversation.expire-after`).
- `POST /v1/conversations/{id}/questions`: a pergunta de continuação é
  reescrita pelo LLM com as últimas 10 mensagens antes da busca, e a
  resposta leva o histórico no prompt; a pergunta reescrita volta na
  resposta e fica na conversa, com as fontes de cada resposta. Reescrita
  vazia ou longa demais dá `502`.
- Log com o id da conversa (`[conversationId]`) e uma linha da reescrita
  (tamanhos, tempo e tokens, sem o texto).
- Parte 7 do roteiro da demo: uma conversa com pergunta de continuação,
  a mesma pergunta avulsa pra comparar e a conversa lida por outra pessoa.

## [0.4.0] - 2026-12-05

Fatia 4: permissão na recuperação, cada pessoa só recebe resposta montada
com trechos dos documentos que ela pode ler (spec 004).

### Adicionado

- Spec 004 (fatia 4, permissão na recuperação) com plan e tasks; ADR 0011
  (identidade e grupos pelo cabeçalho do gateway, sem autenticação na
  aplicação).
- Identidade pelo gateway: toda requisição a `/v1` traz `X-User-Id` e
  `X-User-Groups`; sem o `X-User-Id`, `401` em Problem Details. O
  Actuator continua aberto, e o health mostra o status de cada componente
  sem os detalhes da infraestrutura.
- Log de cada requisição com o id de quem pediu (`[userId]`), ao lado do
  `[documentId]`.
- Documento com dono e grupos que podem lê-lo; a resposta mostra
  `uploadedBy` e `groups`. Os documentos anteriores à 0.4.0 ficam no grupo
  `todos` (migration V3), sem reindexar.
- Upload com `groups` (campo repetido ou com vírgulas): quem envia vira o
  dono e só pode dar acesso a grupos de que participa (`403` dizendo
  qual); até 20 grupos, nome com até 100 caracteres (`400`).
- Listagem, `GET` e trechos de documento só do que a pessoa lê: o dono ou
  quem participa de algum dos grupos. Documento alheio dá `404`, igual a
  um id que não existe.
- Busca e pergunta só com trechos de documentos que a pessoa lê. O filtro
  fica na consulta ao banco, antes do top-k e do LLM, e com a busca
  iterativa do pgvector o top-k continua cheio mesmo usando o índice HNSW.
- Parte 6 do roteiro da demo: um documento só pros organizadores de um
  torneio (PDF gerado por script) e a mesma pergunta por três pessoas.

### Alterado

- O mesmo arquivo enviado de novo só é duplicado (`200`, mesmo id) se for
  do mesmo dono; enviado por outra pessoa, vira outro documento, pra não
  revelar que o primeiro existe.
- Roadmap reorganizado em 7 fatias: permissão na recuperação (4), conversa
  (5), resiliência da indexação (6) e acabamento (7). Autenticação e
  limite de requisições por usuário saem do projeto: ficam no gateway e no
  serviço de identidade na frente da aplicação.

## [0.3.0] - 2026-12-04

Fatia 3: consulta RAG, a pergunta respondida pelo LLM com as fontes
(spec 003).

### Adicionado

- Spec 003 (fatia 3, consulta RAG) com plan e tasks; ADR 0009 (LLM pelo
  `ChatClient` do Spring AI, com o provedor trocável por configuração) e
  ADR 0010 (recuperação separada da resposta pelo LLM).
- Backlog: expor a busca como servidor MCP.
- `POST /v1/questions`: a pergunta vira embedding, os trechos acima do
  limiar de similaridade (0,65) vão pro LLM com as instruções, e a
  resposta volta com as fontes citadas (documento, trecho, páginas, score
  e texto). Sem trecho acima do limiar, "não encontrei" sem chamar o LLM.
- Prompt em arquivos versionados (`src/main/resources/prompts/`): só os
  trechos, citação `[n]`, "não sei" em vez de completar, resposta na
  língua da pergunta (português quando ela se escreve igual em espanhol),
  trecho tratado como dado e não como instrução.
- Saída estruturada: o LLM devolve texto e números dos trechos usados num
  JSON com schema; número que não corresponde a trecho enviado é
  descartado.
- Dois provedores do LLM, escolhidos por `AI_CHAT_PROVIDER`: Gemini Flash
  (`google-genai`, com a `GEMINI_API_KEY`) e Groq (`openai`, com o
  `gpt-oss-120b` e a `GROQ_API_KEY`). Sem a variável, um LLM fake; com a
  variável e sem a chave, a aplicação não sobe.
- Limites do provedor: limite por minuto com espera curta repete uma vez;
  espera longa responde `503` com `Retry-After`; cota do dia e provedor
  fora, `503`; resposta fora do formato, `502`. O retry dos SDKs e o do
  Spring AI ficam desligados.
- Log de cada pergunta com o tempo de cada etapa, trechos acima do
  limiar, tokens gastos e se houve resposta, sem o texto da pergunta.
- Regras de arquitetura no build (ArchUnit): só `infrastructure/ai` usa
  pacote de provedor, e toda classe fica num pacote de papel da tabela do
  `docs/sdd.md`.
- Parte 5 do `docs/demo.http`: perguntas ao LLM.
- Backlog: reindexação de todos os documentos pra trocar o modelo de
  embedding.

### Alterado

- Spring Boot 4.1.3 (o Spring AI 2.0.3 é compilado contra ele).
- Domínio `query` dividido em `retrieval` (busca, top-k e limiar, sem LLM)
  e `chat` (prompt, LLM e citações), com as regras no `ArchitectureTest`
  (ADR 0010). As propriedades `search.default-top-k`, `search.max-top-k` e
  `question.similarity-threshold` viram `retrieval.default-top-k`,
  `retrieval.max-top-k` e `retrieval.similarity-threshold`.
- Pacotes por papel revistos: o tratamento de erro HTTP sai de
  `shared.controller` pra `shared.handler`; o advisor e os tradutores de
  erro do LLM ganham `advisor` e `translator`; dublês e fixtures de teste
  vão pra `support`. A tabela de papéis passa pro `docs/sdd.md`.
- Spec 003 na 0.3.3: pergunta que se escreve igual em português e em
  espanhol é respondida em português; a demo D1 roda só no Groq; o GIF no
  README sai do escopo.

## [0.2.0] - 2026-12-04

Fatia 2: indexação de verdade e busca semântica sem LLM (spec 002).

### Adicionado

- Licença MIT.
- Spec 002 (fatia 2, indexação) com plan e tasks.
- ADR 0007 (embeddings com o Gemini Embedding 2, 768 dimensões, pela API
  REST) e ADR 0008 (tabela própria de trechos com JDBC).
- Indexação de verdade no lugar do stub: o texto do PDF e do DOCX é
  extraído (Apache Tika), dividido em trechos com a página de origem, e
  cada trecho ganha um embedding (Gemini com `GEMINI_API_KEY`, fake sem
  ela). Os trechos são gravados no pgvector na mesma transação que marca o
  documento `INDEXED`.
- Log do progresso da indexação: lotes, tempo e esperas pelo limite do
  provedor.
- `GET /v1/documents/{id}/chunks`: trechos de um documento indexado, na
  ordem, com texto e páginas.
- `POST /v1/search`: busca semântica sem LLM, com os trechos mais parecidos
  com a pergunta, o documento de origem e o score; `503` com `Retry-After`
  quando o provedor de embedding está no limite.

### Alterado

- Upload: DOCX é reconhecido pelo conteúdo mesmo sem a extensão ou com o
  nome de outro tipo (antes, recusado), efeito dos módulos de extração do
  Tika.
- Documento sem texto, ilegível ou protegido por senha, e cota diária do
  provedor de embedding esgotada, vão pra `FAILED` sem retentativa.
- Desligar a aplicação no meio de uma indexação não marca o documento
  `FAILED`: ele volta a ser processado na próxima subida.
- Spec 002 na 0.2.2: `query` com mais de 2.000 caracteres na busca
  responde `400`.
- Roadmap: busca semântica (`POST /v1/search`) e espera no `429` do
  provedor passam pra fatia 2; retomar a indexação de onde parou entra no
  backlog.

## [0.1.0] - 2026-11-23

Fatia 1: ingestão ponta a ponta (spec 001), com indexador stub.

### Adicionado

- Documentação: visão, arquitetura, roadmap e ADRs 0001 a 0006.
- Spec 001 (fatia 1, ingestão) com plan e tasks.
- Projeto Gradle (Groovy DSL, wrapper 9.8.2), Java 25, Spring Boot 4.1.2 e
  Lombok; versão do projeto lida do arquivo `VERSION`.
- `docker-compose.yml` com PostgreSQL 18 + pgvector, Kafka 4.3 (KRaft) e
  RustFS, com healthcheck e limite de memória.
- Configuração da aplicação para banco e Kafka, lendo o mesmo `.env` do
  compose.
- README com visão geral e como rodar.
- Base de testes de integração com Testcontainers (PostgreSQL + pgvector,
  Kafka e RustFS) e teste de fumaça da infraestrutura.
- Tabela `document` (migration V1, com `unique` no SHA-256 e `check` nos
  status), entidade `Document` e `DocumentRepository`.
- `DocumentLifecycle`: registro do documento e transições de status por
  `UPDATE` condicional, seguras sob concorrência.
- Storage S3 (`ObjectStorage`, implementação `S3Integration`), com criação
  do bucket na subida.
- Storage no `/actuator/health` (`StorageHealthIndicator`).
- Detecção do tipo de arquivo pelo conteúdo (PDF e DOCX, com Tika).
- Evento `DocumentUploadedEvent` no tópico `document-uploaded` (3
  partições, chave = `documentId`), publicado com confirmação do Kafka.
- Upload (`DocumentUploadService`): tipo pelo conteúdo, SHA-256 em stream,
  duplicado devolve o existente ou reenfileira (`RECEIVED`/`FAILED`), grava
  no storage, registra e publica.
- API `POST /v1/documents` (202 novo ou reenfileirado, 200 duplicado),
  `GET /v1/documents/{id}` e `GET /v1/documents` paginado com filtro por
  status; erros em Problem Details (400, 404, 413, 415, 500, 503).
- Consumidor do `document-uploaded`: assume o documento, confere o SHA-256
  do original no storage e marca `INDEXED` (indexador stub da fatia 1).
- Falha na indexação: até 3 novas tentativas (1 s, 2 s, 4 s) pra erro
  inesperado; arquivo sumido, hash diferente ou documento inexistente vão
  direto pra `FAILED` com o motivo; mensagem malformada é descartada sem
  travar a partição.
- `documentId` em todas as linhas de log do fluxo, dos dois lados do Kafka
  (MDC); Kafka no `/actuator/health`, com o status de cada componente.
- Roteiro da demo (`docs/demo.http`, REST Client do VS Code) e seção "Demo"
  no README, com o download do corpus.
