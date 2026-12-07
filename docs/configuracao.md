# Como rodar e configurar

O README mostra o caminho curto; aqui fica o resto: os provedores de IA, a
API, o perfil de observabilidade, o corpus da demo e os comandos de teste e
qualidade.

## Subir

Pré-requisitos: JDK 25 e Docker com Compose.

```bash
cp .env.example .env          # opcional: sem .env valem os mesmos padrões
docker compose up -d          # PostgreSQL, Kafka, storage S3 e MongoDB
./gradlew bootRun             # aplicação em http://localhost:8080
```

| Serviço | Endereço |
| --- | --- |
| Aplicação (health) | http://localhost:8080/actuator/health |
| Console do storage | http://localhost:9001/rustfs/console/ (usuário e senha: `STORAGE_ACCESS_KEY` / `STORAGE_SECRET_KEY` do `.env`) |
| PostgreSQL | `localhost:5432`, banco `dka` |
| Kafka | `localhost:9092` |
| MongoDB (conversas) | `localhost:27017`, banco `dka` (usuário e senha: `MONGODB_USER` / `MONGODB_PASSWORD` do `.env`) |
| Swagger UI (a API, com os cabeçalhos em "Authorize") | http://localhost:8080/swagger-ui.html |
| Métricas | http://localhost:8080/actuator/prometheus |

## Provedores de IA

### Embedding

Os embeddings (vetores que representam o
sentido de cada trecho) vêm do Gemini. Crie uma chave no
[Google AI Studio](https://aistudio.google.com/apikey) e ponha em
`GEMINI_API_KEY` no `.env`. Sem a chave, a aplicação sobe com um embedding
fake e avisa no log: tudo funciona, mas a busca só acha texto idêntico. No
plano gratuito, o Google pode usar o conteúdo enviado pra melhorar os
produtos dele; o corpus da demo é público, e um uso corporativo pediria o
plano pago ([ADR 0007](adr/0007-embedding-gemini.md)).

### LLM

A resposta às perguntas vem de um LLM, escolhido pela
variável `AI_CHAT_PROVIDER`:

| `AI_CHAT_PROVIDER` | LLM | Chave no `.env` |
| --- | --- | --- |
| (sem a variável) | fake: responde citando o primeiro trecho, pra testar o fluxo | — |
| `openai` | Groq, `openai/gpt-oss-120b`, pela API compatível com a da OpenAI | `GROQ_API_KEY` ([console.groq.com](https://console.groq.com/keys)) |
| `google-genai` | Gemini Flash | `GEMINI_API_KEY` (a mesma do embedding) |

```bash
AI_CHAT_PROVIDER=openai ./gradlew bootRun
```

Provedor escolhido sem a chave dele não sobe. No plano gratuito, o Groq dá
1.000 perguntas por dia e o Gemini Flash, 20; pergunta sem trecho
relevante responde "não encontrei" sem chamar o LLM e não gasta cota
([ADR 0009](adr/0009-llm-spring-ai-chatclient.md)).

## API

A aplicação roda atrás de um gateway que autentica a pessoa e
repassa quem ela é em cabeçalhos. Toda requisição a `/v1` leva
`X-User-Id` (quem é) e `X-User-Groups` (os grupos dela, separados por
vírgula); sem o `X-User-Id`, a resposta é `401`. Exposta sem o gateway na
frente, qualquer um forjaria esses cabeçalhos
([ADR 0011](adr/0011-identidade-pelo-gateway.md)). Cada pessoa
só vê, e só recebe nas respostas, trechos dos documentos que ela lê: os que
enviou e os dos grupos de que participa. O filtro fica na busca, antes do
LLM, e o documento alheio responde `404`, como um id que não existe. Os
documentos enviados antes da 0.4.0 ficam no grupo `todos`.

Os endpoints, os parâmetros e as respostas estão no Swagger UI
(http://localhost:8080/swagger-ui.html) e na spec OpenAPI
(http://localhost:8080/v3/api-docs). No Swagger, "Authorize" preenche os
dois cabeçalhos em toda requisição.

### Exemplos

Exemplo, com as regras completas indexadas e o Groq (resposta e trechos
encurtados):

```http
POST /v1/questions
X-User-Id: demo
X-User-Groups: todos
Content-Type: application/json

{ "question": "como funciona trample?" }
```

```json
{
  "answered": true,
  "answer": "Trample permite que, ao atacar, o controlador da criatura primeiro atribua dano letal às criaturas que a bloqueiam. Depois que todo o dano letal foi atribuído, qualquer dano excedente pode ser distribuído como o controlador desejar entre as criaturas bloqueadoras restantes e o jogador (ou planeswalker) que está sendo atacado. [...] [1][2]",
  "sources": [
    {
      "number": 1,
      "documentId": "a886b360-2fcb-4da8-be65-29e07223a1d7",
      "documentTitle": "Comprehensive Rules",
      "chunkIndex": 304,
      "pageStart": 152,
      "pageEnd": 153,
      "score": 0.76,
      "content": "The ability has no effect when a creature with trample is blocking or is dealing [...]"
    },
    {
      "number": 2,
      "documentId": "a886b360-2fcb-4da8-be65-29e07223a1d7",
      "documentTitle": "Comprehensive Rules",
      "chunkIndex": 305,
      "pageStart": 153,
      "pageEnd": 153,
      "score": 0.70,
      "content": "The attacking creature’s controller can divide the rest of the damage as they [...]"
    }
  ]
}
```

A resposta sai na língua da pergunta, mesmo com as regras em inglês.
Pergunta sem relação com os documentos ("qual a receita de bolo de
cenoura?") responde `"answered": false` e "Não encontrei essa informação
nos documentos.", sem chamar o LLM.

Numa conversa, a pergunta de continuação é reescrita antes da busca. Depois
de "como funciona trample?" na mesma conversa (`POST /v1/conversations`
cria; resposta e trechos encurtados):

```http
POST /v1/conversations/8ec5c8fc-328b-4e6a-876f-563af5c89875/questions
X-User-Id: demo
X-User-Groups: todos
Content-Type: application/json

{ "question": "e se ela também tiver first strike?" }
```

```json
{
  "answered": true,
  "answer": "Quando uma criatura tem tanto Trample quanto First Strike, ela atribui o dano no passo de dano de combate de First Strike. Nesse passo, apenas as criaturas com First Strike (ou Double Strike) atribuem dano (regra 702.4b) [4]. As regras de Trample continuam válidas nesse passo: o controlador primeiro deve atribuir dano letal a cada criatura bloqueadora e, depois de cumprir esse requisito, pode distribuir o dano excedente ao jogador ou planeswalker que está sendo atacado (regra 702.19b) [1]. [...]",
  "rewrittenQuestion": "E se a criatura com trample também tiver first strike?",
  "sources": [
    {
      "number": 1,
      "documentId": "a886b360-2fcb-4da8-be65-29e07223a1d7",
      "documentTitle": "Comprehensive Rules",
      "chunkIndex": 304,
      "pageStart": 152,
      "pageEnd": 153,
      "score": 0.78,
      "content": "The ability has no effect when a creature with trample is blocking or is dealing [...]"
    },
    {
      "number": 4,
      "documentId": "a886b360-2fcb-4da8-be65-29e07223a1d7",
      "documentTitle": "Comprehensive Rules",
      "chunkIndex": 294,
      "pageStart": 147,
      "pageEnd": 148,
      "score": 0.72,
      "content": "702.4. Double Strike [...]"
    }
  ]
}
```

Avulsa (`POST /v1/questions`), a mesma pergunta não sabe quem é "ela": a
resposta fala de first strike e double strike, sem trample.

## Métricas e traces (opcional)

Um perfil do compose sobe o Prometheus,
o Grafana com um painel pronto (documentos por status, duração da
indexação, outbox, perguntas por resultado, duração de cada etapa, tokens
e recusas do provedor) e o Jaeger, que mostra os traces: o do upload segue
pelo outbox e pelo Kafka até o fim da indexação, e o da pergunta tem um
span por etapa. Com `OTEL_EXPORT_ENABLED=true` no `.env`, a aplicação manda
os traces pro Jaeger; sem ele, gera e descarta. Cada linha de log de uma
requisição leva o id do trace.

```bash
docker compose --profile observability up -d
```

| Serviço | Endereço |
| --- | --- |
| Grafana (painel, sem login) | http://localhost:3000 |
| Jaeger (traces) | http://localhost:16686 |
| Prometheus | http://localhost:9090 |

O `/actuator` fica na porta da API, aberto como o health: o gateway só
encaminha `/v1/**` (ADR 0011). Num deploy de verdade, o primeiro passo é
uma porta de gerenciamento própria (`management.server.port`).

## Demo e corpus

O roteiro está em [demo.http](demo.http), pra extensão
[REST Client](https://marketplace.visualstudio.com/items?itemName=humao.rest-client)
do VS Code: upload, acompanhamento do status até `INDEXED`, duplicado,
listagem e os erros (tipo não aceito, arquivo vazio, id inexistente). A
segunda parte mostra o Kafka guardando o pedido enquanto a aplicação está
fora do ar; a terceira, a indexação de verdade, os trechos e a busca
semântica; a quarta, a aplicação derrubada no meio de uma indexação; a
quinta, as perguntas ao LLM; a sexta, quem lê o quê: um documento só pros
organizadores de um torneio e a mesma pergunta feita por três pessoas de
grupos diferentes; a sétima, uma conversa com pergunta de continuação,
comparada com a mesma pergunta avulsa; a oitava, o upload com o Kafka fora
do ar e o reprocesso de um documento que falhou; a nona, o painel e os
traces com o perfil de observabilidade.

O corpus da demo são as Comprehensive Rules de Magic: The Gathering
(veja [visão](visao.md)). Baixe o PDF e o DOCX em
<https://magic.wizards.com/en/rules> e salve como
`docs/corpus/comprehensive-rules.pdf` e `docs/corpus/comprehensive-rules.docx`
(a pasta fica fora do git).

As regras completas levam de 9 a 11 min pra indexar e gastam metade da
cota diária do Gemini. Com o embedding fake o tempo é o mesmo: o limite de
pedidos por minuto vale pros dois. Pra demo do dia a dia, um recorte com
as regras 702.1 a 702.22 (habilidades de palavra-chave) indexa em menos de
um minuto. Com o `poppler-utils`:

```bash
mkdir -p /tmp/recorte-702
pdfseparate -f 146 -l 154 docs/corpus/comprehensive-rules.pdf /tmp/recorte-702/p-%03d.pdf
pdfunite /tmp/recorte-702/p-*.pdf docs/corpus/keyword-abilities-702.pdf
```

As páginas valem pra versão de 06/11/2026 das regras; outra versão pode
deslocar. Confira com `pdftotext -f 146 -l 146 docs/corpus/comprehensive-rules.pdf -`.

Pra começar do zero, `docker compose down -v` apaga os dados do banco, do
Kafka, do storage e as conversas.

## Testes e qualidade

Testes unitários e de integração (Testcontainers sobe os containers deles; nenhum chama provedor de IA):

```bash
./gradlew build
```

Com a cobertura (`build/reports/jacoco/test/html/index.html`), como no CI:

```bash
./gradlew build jacocoTestReport
```

Vulnerabilidades conhecidas nas dependências (OWASP Dependency-Check,
relatório em `build/reports/dependency-check/`), com a `NVD_API_KEY` no
`.env`. A primeira execução baixa a base do NVD (~15 min):

```bash
./gradlew dependencyCheckAnalyze
```

O CI roda o build com a cobertura e a análise do
[SonarCloud](https://sonarcloud.io/summary/new_code?id=AndrewsSouz_domain-knowledge-ai)
a cada push na `main` e em pull request; o Dependency-Check, também toda
semana, e falha com vulnerabilidade de CVSS 7 ou mais (supressões
justificadas em `config/dependency-check-suppressions.xml`).

### Avaliação das respostas

Um conjunto de 28 perguntas sobre as regras (respondíveis, sem resposta,
sem relação e continuações de conversa) feito à aplicação no ar, pela API:
mede se a busca traz a regra certa (recall@5, MRR), se a resposta a cita e
se as perguntas sem resposta são recusadas. Com a aplicação rodando com o
`.env` de verdade e as regras completas indexadas:

```bash
./gradlew evaluate
```

Leva ~8 min no plano gratuito do Groq (a avaliação espera quando o provedor
está no limite) e escreve o relatório em `build/evaluation/`. Fica fora do
`./gradlew build`: chama o provedor pago. A linha de base e a análise dos
erros estão em [avaliacao.md](avaliacao.md).
