# Arquitetura

As caixas são **responsabilidades lógicas dentro de uma aplicação Spring
Boot** (ADR 0002), não serviços separados. O esboço inicial está em
`docs/diagramas/excalidraw-v0.png`.

## 1. Componentes

| Componente | Lado | Responsabilidade |
| --- | --- | --- |
| `SecurityConfiguration` + `GatewayHeaderAuthenticationFilter` | síncrono | Lê quem chama nos cabeçalhos do gateway (`X-User-Id`, `X-User-Groups`) e devolve `401` sem eles. A aplicação não autentica (ADR 0011). O controller recebe a pessoa como `Caller`. |
| `DocumentUploadController` + `DocumentReprocessController` + `DocumentController` | síncrono | `POST /v1/documents` (upload), `POST /v1/documents/{id}/reprocess` e `GET /v1/documents` (leitura). Recebem, delegam, traduzem o resultado em HTTP. |
| `DocumentUploadService` | síncrono | Orquestra o upload: valida os grupos (só os de quem envia), calcula o hash, trata duplicado (por dono), grava no storage e registra o documento com o evento. |
| `DocumentReprocessService` | síncrono | Reprocesso de um documento `FAILED` pelo dono, com o arquivo que já está no storage (spec 006). |
| `DocumentEnqueuer` + `Outbox` | síncrono | Muda o documento e grava o evento no outbox na mesma transação (§2, ADR 0013). Ninguém publica direto no Kafka. |
| `OutboxPublisher` + `DocumentQueuedListener` | assíncrono | A cada 2 s, publica os eventos pendentes do outbox em ordem, esperando a confirmação do Kafka; o documento vira `QUEUED` na mesma transação. |
| `IngestionConsumer` | assíncrono | Só recebe o evento e delega. Não toca no banco. |
| `DocumentIndexingService` | assíncrono | Assume o documento, chama extração, chunking, embeddings e gravação dos vetores, marca o resultado. |
| `TextExtractor` / `TextChunker` | assíncrono | Texto do arquivo, página a página (Tika) / divisão em trechos. Separados pra permitir OCR no futuro. |
| `EmbeddingService` + `EmbeddingIntegration` | assíncrono e consulta | Regra de embedding (lote, limite do provedor) / adaptador do provedor de IA. |
| `ChunkRepository` + `ChunkQueryService` | assíncrono e consulta | Grava os trechos com os vetores e busca por similaridade só entre os documentos que a pessoa lê (pgvector, ADR 0003 e 0008; filtro no §3). Outros pacotes leem pelo `ChunkQueryService`. |
| `S3Integration` | os dois | Grava o original no upload; lê no processamento (ADR 0005). |
| `DocumentRepository` + `DocumentLifecycle` + `DocumentQueryService` | os dois | Metadados e ciclo de vida. O `DocumentLifecycle` é a única porta pra mudar status; o `DocumentQueryService`, pra ler: a API só vê o que a pessoa lê, e o documento alheio dá `404`, como o que não existe. |
| `RetrievalService` | consulta | Recuperação sem LLM: embedding da pergunta, top-k e limiar de similaridade. Atende o `POST /v1/search` e o `chat` (§3, ADR 0010). |
| `QuestionAnsweringService` + `ChatClient` | consulta | Pede os trechos relevantes ao `RetrievalService`, monta o prompt (com o histórico, numa conversa), chama o LLM pelo `ChatClient` do Spring AI e devolve a resposta com as fontes (§3, ADR 0009). |
| `QuestionRewriter` | consulta | Numa conversa, reescreve a pergunta de continuação com o histórico pra que ela se entenda sozinha; é ela que vai pra busca (§3.1, spec 005). |
| `ConversationController` + `ConversationService` | consulta | `/v1/conversations`: cria, lista, lê e pergunta. Orquestra a pergunta na conversa: janela do histórico, reescrita, resposta, gravação do par (§3.1). |
| `ConversationRepository` | consulta | A conversa no MongoDB, um documento com as mensagens; sempre filtrando por dono, e expiração por TTL (ADR 0012). |

Regras que guiam o desenho:

- O arquivo vai pro storage **antes** do evento: o evento leva só a
  referência (ADR 0004).
- Publicador e consumidor são adaptadores finos; quem muda status é o
  serviço, pelo `DocumentLifecycle`. Nenhum domínio usa o `KafkaTemplate`:
  o evento vai pro outbox, na transação do dado que o gerou (ADR 0013, regra
  no `ArchitectureTest`).
- Storage e embedding ficam atrás de uma interface própria; o LLM, atrás do
  `ChatClient` do Spring AI, que já é a abstração portável (ADR 0009).
  Trocar de provedor não mexe na regra. O Kafka fica atrás de adaptadores
  finos (`OutboxPublisher`, `IngestionConsumer`), sem interface.
- No código, os domínios (`document`, `ingestion`, `indexing`, `retrieval`,
  `chat`, `conversation`) ficam no primeiro nível dos pacotes, e os clientes de sistemas
  externos (S3, provedor de IA) em `infrastructure/` (ADR 0002; tabela de
  papéis no `docs/sdd.md`).
- Quem chama vem do gateway, por cabeçalho; só `shared.security` e a
  configuração dele conhecem o Spring Security, e os domínios recebem a
  pessoa como parâmetro (`Caller`, ADR 0011).

## 2. Fluxo de ingestão (fatias 1, 2 e 6)

```mermaid
flowchart LR
    client([Cliente]) -->|"POST /v1/documents"| ctrl[DocumentUploadController]
    ctrl --> up[DocumentUploadService]
    up -->|"1. put original"| s3i[S3Integration]
    s3i --> s3[(RustFS / S3)]
    up -->|"2. documento RECEIVED + evento<br/>(uma transação)"| enq[DocumentEnqueuer]
    enq --> pg[("PostgreSQL<br/>document + outbox_event")]
    pub[OutboxPublisher] -->|"3. a cada 2 s: pendentes"| pg
    pub -->|"4. publish, espera o ack"| kafka{{"Kafka<br/>document-uploaded"}}
    pub -->|"5. publicado + QUEUED"| pg

    kafka --> cons[IngestionConsumer]
    cons --> idx[DocumentIndexingService]
    idx -->|status| pg
    idx -->|get original| s3i
    idx --> ext[TextExtractor]
    idx --> chk[TextChunker]
    idx --> emb[EmbeddingService]
    emb --> embi[EmbeddingIntegration]
    embi --> ai[(Gemini)]
    idx --> vdb[ChunkRepository]
    vdb --> pgv[("PostgreSQL + pgvector")]
```

`PostgreSQL` e `PostgreSQL + pgvector` são o **mesmo servidor** (ADR 0003),
desenhados separados só pra mostrar os dois papéis.

### Sequência do upload (síncrono; outbox desde a fatia 6)

```mermaid
sequenceDiagram
    autonumber
    participant C as Cliente
    participant API as DocumentUploadController
    participant U as DocumentUploadService
    participant S3 as S3Integration
    participant DB as Postgres (document + outbox_event)
    participant P as OutboxPublisher
    participant K as Kafka
    C->>API: POST /v1/documents (arquivo)
    API->>U: upload(file)
    U->>U: valida tipo e tamanho, calcula SHA-256
    U->>DB: já existe esse SHA-256 (do mesmo dono)?
    alt duplicado em RECEIVED, QUEUED, PROCESSING ou INDEXED
        U-->>C: 200 + documento existente
    else duplicado em FAILED
        U->>DB: transação: status=RECEIVED (limpa o erro) + evento
        U-->>C: 202 (reenfileirado)
    else novo
        U->>S3: put documents/{id}/v1/original.pdf
        U->>DB: transação: insert status=RECEIVED + evento
        U-->>C: 202 + Location {id, status: RECEIVED}
    end
    loop a cada 2 s
        P->>DB: pendentes (for update skip locked)
        P->>K: publish, espera o ack
        P->>DB: publicado + status=QUEUED
    end
```

O `POST /v1/documents/{id}/reprocess` faz o mesmo que o duplicado em
`FAILED`, sem o arquivo: só o dono pede, e o documento tem que estar
`FAILED` (spec 006).

## 3. Fluxo de consulta (fatia 3)

```mermaid
flowchart LR
    client([Cliente]) -->|"POST /v1/questions"| qc[QuestionController]
    qc --> qa[QuestionAnsweringService]
    qa -->|"1. trechos relevantes"| ret["RetrievalService<br/>(aplica o limiar)"]
    ret -->|"embed pergunta"| emb[EmbeddingService]
    ret -->|"top-k entre os<br/>trechos permitidos"| vdb[ChunkQueryService]
    vdb --> pgv[("PostgreSQL + pgvector")]
    qa -->|"2. monta prompt<br/>só com os trechos"| pb[PromptBuilder]
    qa -->|"3. gera resposta"| chat[ChatClient]
    chat --> adv[ProviderErrorAdvisor]
    adv --> llm[("LLM<br/>Gemini ou Groq")]
    qa -->|"4. resposta + fontes"| client
```

A recuperação (passo 1) é o domínio `retrieval`, que já existia na fatia 2
como busca semântica sem LLM (`POST /v1/search`); o prompt e o LLM ficam
no domínio `chat`, que pede os trechos ao `retrieval` e não sabe como
foram achados (ADR 0010).

O filtro de permissão fica na consulta ao banco, antes do top-k (spec
004): só entram trechos de documentos de que a pessoa é dona ou de cujos
grupos participa. Filtrar a resposta depois não serviria, porque o LLM já
teria lido o trecho proibido. E filtrar só depois de achar os *k* mais
parecidos devolveria menos de *k* quando parte deles fosse proibida. Com o
índice HNSW, a consulta liga a busca iterativa do pgvector
(`hnsw.iterative_scan = strict_order`): o índice continua andando no grafo
até completar os *k* entre os permitidos.

Sem trecho acima do limiar de similaridade, a resposta é "não encontrei isso
nos documentos", sem chamar o LLM. Isso evita resposta inventada e economiza
chamada.

O provedor do LLM é escolhido por `AI_CHAT_PROVIDER` (`google-genai` ou
`openai`, este apontado pro Groq); sem ela, um LLM fake. O advisor traduz o
erro do provedor e faz no máximo uma repetição curta; o retry dos SDKs fica
desligado (ADR 0009).

### 3.1 Pergunta numa conversa (fatia 5)

```mermaid
flowchart LR
    client([Cliente]) -->|"POST /v1/conversations/{id}/questions"| cc[ConversationController]
    cc --> cs[ConversationService]
    cs -->|"1. últimas 10 mensagens<br/>(só do dono)"| mongo[("MongoDB")]
    cs -->|"2. com histórico:<br/>reescreve a pergunta"| rw[QuestionRewriter]
    rw --> llm[("LLM")]
    cs -->|"3. resposta: busca pela reescrita,<br/>prompt com o histórico"| qa[QuestionAnsweringService]
    qa --> llm
    cs -->|"4. grava o par"| mongo
    cs -->|"resposta + fontes<br/>+ pergunta reescrita"| client
```

A busca não lê a conversa: "e se ela também tiver first strike?" vira um
vetor só de "first strike". Por isso, com histórico, o LLM reescreve a
pergunta antes da busca ("como trample e first strike funcionam juntos?").
A resposta usa a pergunta original, com as últimas mensagens no prompt; os
trechos continuam passando pelo filtro de permissão. O `chat` não sabe que
a conversa existe: recebe o histórico como parâmetro, e o ArchUnit trava
isso. A conversa fica no MongoDB, separada da base de conhecimento (ADR
0012).

## 4. Ciclo de vida do documento

```mermaid
stateDiagram-v2
    [*] --> RECEIVED: original no S3 + linha no banco
    RECEIVED --> QUEUED: evento publicado pelo outbox
    RECEIVED --> PROCESSING: consumidor mais rápido que o publicador
    QUEUED --> PROCESSING: consumidor pegou
    PROCESSING --> PROCESSING: mensagem reentregue após queda
    PROCESSING --> INDEXED: trechos gravados
    PROCESSING --> FAILED: erro não retentável ou retries esgotados
    FAILED --> RECEIVED: reprocesso ou mesmo arquivo reenviado
    INDEXED --> [*]
```

- Cada seta é um `UPDATE` condicional (`WHERE status IN (...)`), feito só
  pelo `DocumentLifecycle`; transição fora do desenho não muda nada.
- Todo documento `RECEIVED` tem o evento no outbox. Se ele fica muito tempo
  assim, o Kafka está fora: o evento espera na tabela, e o log avisa com um
  `WARN` por minuto (§6).
- Na fatia 2, gravar os trechos e mudar pra `INDEXED` acontece **na mesma
  transação**, porque metadados e vetores estão no mesmo Postgres
  (ADR 0003). Ou os dois acontecem, ou nenhum.

## 5. Evento Kafka

Tópico `document-uploaded`, chave da
mensagem = `documentId` (garante ordem por documento na mesma partição).

```json
{
  "eventId": "0b6f3c1e-...",
  "eventType": "DOCUMENT_UPLOADED",
  "occurredAt": "2026-11-22T14:03:00Z",
  "documentId": "7d2a...",
  "version": 1,
  "storageKey": "documents/7d2a.../v1/original.pdf",
  "contentType": "application/pdf",
  "sha256": "9f86d08..."
}
```

- `eventId`: pra rastreio (sai no log do consumidor). A idempotência vem do
  status do documento, não do evento (§6, entrega duplicada).
- O consumidor usa só `documentId` e `version`: o resto ele lê do banco, que
  é a fonte da verdade (o evento pode ter sido publicado antes de uma
  mudança no documento). O SHA-256 que ele confere contra o arquivo baixado
  é o do banco.
- `storageKey`, `contentType` e `sha256` descrevem o arquivo pra rastreio e
  pra outro consumidor do tópico que não tenha acesso ao banco.
- Sem o conteúdo do arquivo (ADR 0004).

## 6. Riscos conhecidos (registrados, resolvidos depois)

- **Dual write (banco + Kafka), resolvido na fatia 6:** até a 0.5.0, o
  upload gravava o documento e publicava no Kafka na mesma requisição. Com
  o Kafka fora, o documento ficava `RECEIVED` e a API respondia `503`; e um
  timeout do producer não garantia que a mensagem não tinha chegado. Agora
  o evento é gravado na tabela `outbox_event` na mesma transação do
  documento (**Transactional Outbox**, ADR 0013), e o `OutboxPublisher`
  manda pro Kafka depois. Com o Kafka fora, o upload responde `202`, e o
  evento sai quando ele volta.
- **Publicação por polling:** o publicador consulta a tabela a cada 2 s, e
  o evento espera até um ciclo pra sair. Se a aplicação cair entre
  publicar e confirmar, o evento sai de novo (pelo menos uma vez; a
  entrega duplicada abaixo cobre). A evolução (acordar o publicador no
  commit, ou CDC) está no backlog e no ADR 0013.
- **Entrega duplicada:** o Kafka garante "pelo menos uma vez". O consumidor
  ignora evento de documento que já está `INDEXED` ou `FAILED` naquela
  versão; em `PROCESSING` ele processa de novo (a aplicação pode ter caído no
  meio), o que é seguro porque os trechos têm id determinístico
  (`documentId:version:index`).
- **Limite do provedor (429):** fatia 2. A indexação respeita os limites
  por minuto, espera e repete no `429`, e vai pra `FAILED` quando a cota do
  dia acaba (spec 002, RF7).
- **Desligamento no meio da indexação:** ao parar, o Spring Kafka não
  interrompe a thread do listener, só espera até 10 s. As esperas pelo
  limite do provedor acordam assim que o contexto começa a fechar, a
  mensagem volta sem confirmar o offset e o documento fica `PROCESSING` até
  a próxima subida, nunca `FAILED` (plan 002 §9).
- **Cabeçalho forjado:** a aplicação confia no `X-User-Id` que chega. Ela
  só pode ser alcançada pelo gateway, e o gateway apaga esses cabeçalhos
  quando vêm do cliente (ADR 0011). Pelo mesmo motivo, o health do
  Actuator nunca mostra os detalhes da infraestrutura: qualquer requisição
  com o cabeçalho conta como autenticada.
- **Máquina de desenvolvimento modesta (~8 GB de RAM):** Kafka em modo KRaft com um nó e heap
  limitado, sem Kafka UI nem Zookeeper (detalhe no plan da fatia 1); MongoDB
  com o cache em 256 MB e limite de 512 MB no compose (plan da fatia 5).

## 7. Observabilidade (fatia 7)

Métricas pelo Micrometer, lidas pelo Prometheus em `/actuator/prometheus`;
traces pelo Micrometer Tracing com a ponte pro OpenTelemetry, exportados em
OTLP pro Jaeger só quando `OTEL_EXPORT_ENABLED` está ligada (sem coletor,
os spans são gerados e descartados). O código usa a API `Observation` do
Micrometer, explícita, sem AOP: cada observação vira um timer e um span ao
mesmo tempo. O OpenTelemetry direto só aparece em `infrastructure` e na
configuração (regra no `ArchitectureTest`).

### 7.1 O trace do upload atravessa o outbox

```mermaid
sequenceDiagram
    autonumber
    participant C as Cliente
    participant API as Upload (requisição)
    participant DB as outbox_event
    participant P as OutboxPublisher
    participant K as Kafka
    participant I as Indexação
    C->>API: POST /v1/documents (abre o trace)
    API->>DB: evento + traceparent do span atual
    API-->>C: 202
    Note over DB,P: segundos ou horas (Kafka fora)
    P->>DB: pendentes
    P->>P: span "outbox publish", filho do traceparent guardado
    P->>K: mensagem com o traceparent no cabeçalho
    K->>I: consumo continua o trace
    I->>I: "index document": extração, lotes de embedding, gravação
```

O publicador roda em outra thread, às vezes muito depois do upload. Sem o
`traceparent` guardado junto do evento, a indexação começaria um trace
solto (ADR 0014). Com ele, o trace vai da requisição ao `INDEXED`, e o
buraco entre o upload e a publicação aparece na linha do tempo.

### 7.2 O que é medido

- **Indexação:** documentos por status (`dka.documents`, contado no banco a
  cada 30 s), duração por resultado (`dka.indexing`), por etapa (extração,
  lote de embedding, gravação) e a espera pelo limite do provedor
  (`dka.embedding.rate.limit.wait`).
- **Outbox e Kafka:** eventos pendentes e a idade do mais velho
  (`dka.outbox.*`); atraso do consumidor pelas métricas do cliente do
  Kafka.
- **Pergunta:** perguntas por tipo e resultado (`dka.questions`, com "nenhum
  trecho acima do limiar" separado de "o LLM disse que os trechos não
  respondem"), um span e um timer por etapa (histórico, reescrita,
  embedding, busca; o LLM pelas observações do Spring AI, com os tokens) e
  as recusas do provedor por motivo (`dka.llm.provider.refusals`).
- **Log:** cada linha leva o id do trace ao lado de `[userId]`,
  `[conversationId]` e `[documentId]`.

Nenhuma etiqueta de métrica leva id de pessoa, documento ou conversa, nem
texto de pergunta ou documento: o id do documento vai só como atributo do
span. Tarefas agendadas, a leitura do `/actuator` e os filtros do Spring
Security não abrem trace; senão, a cada minuto, dezenas de traces vazios
esconderiam os que importam.

### 7.3 Perfil `observability`

Prometheus, Grafana (com o painel pronto, sem login) e Jaeger (em memória)
sobem só com `docker compose --profile observability up -d`; sem o perfil,
o compose é o de sempre. A aplicação roda fora do compose, e o Prometheus a
lê pelo `host.docker.internal`, no formato OpenMetrics: o `_created` de
cada série põe o primeiro aumento de um contador no `rate()`, e os
exemplars ligam um ponto dos gráficos de duração ao trace no Jaeger. Os
três juntos usam ~240 MB com dados.

O `/actuator` fica na porta da API, aberto como o health: o gateway só
encaminha `/v1/**` (ADR 0011). Num deploy de verdade, ele iria pra uma
porta de gerenciamento própria.
