# domain-knowledge-ai

RAG corporativo em Java e Spring Boot: funcionários sobem documentos internos
(políticas, manuais, procedimentos), um pipeline assíncrono com Kafka indexa o
conteúdo, e qualquer pessoa autorizada pergunta em linguagem natural e recebe
a resposta **com as fontes**.

> **Status:** em construção. Fatias 1 (ingestão, 0.1.0) e 2 (indexação e
> busca semântica sem LLM, 0.2.0) de 5 entregues; a próxima é a consulta
> com LLM e fontes. Veja o [roadmap](docs/roadmap.md).

## Como funciona

```mermaid
flowchart LR
    client([Cliente]) -->|POST /v1/documents| api[API Spring Boot]
    api -->|original| s3[(Storage S3)]
    api -->|metadados e status| pg[(PostgreSQL)]
    api -->|evento com a referência| kafka{{Kafka}}
    kafka --> worker[Indexação]
    worker -->|baixa o original| s3
    worker -->|trechos + embeddings| pgv[(pgvector)]
    client -->|POST /v1/questions| api
    api -->|busca por similaridade| pgv
    api -->|prompt com os trechos| llm[(LLM)]
```

1. **Ingestão:** o upload grava o original no storage, registra o documento
   e publica um evento no Kafka. A API responde na hora com o id e o status.
2. **Indexação:** um consumidor extrai o texto, quebra em trechos, gera
   embeddings e grava no pgvector.
3. **Consulta:** a pergunta vira embedding, os trechos mais parecidos são
   recuperados e o LLM responde só com base neles, citando as fontes.

Detalhes em [docs/arquitetura.md](docs/arquitetura.md); decisões técnicas em
[docs/adr/](docs/adr/).

## Stack

Java 25 · Spring Boot 4.1 · Gradle · Apache Kafka 4 (KRaft) · PostgreSQL 18 +
pgvector · storage S3 (RustFS local) · Flyway · Testcontainers · Apache
Tika · Gemini Embedding 2

## Como rodar

Pré-requisitos: JDK 25 e Docker com Compose.

```bash
cp .env.example .env          # opcional: sem .env valem os mesmos padrões
docker compose up -d          # PostgreSQL, Kafka e storage S3
./gradlew bootRun             # aplicação em http://localhost:8080
```

| Serviço | Endereço |
| --- | --- |
| Aplicação (health) | http://localhost:8080/actuator/health |
| Console do storage | http://localhost:9001/rustfs/console/ (usuário e senha: `STORAGE_ACCESS_KEY` / `STORAGE_SECRET_KEY` do `.env`) |
| PostgreSQL | `localhost:5432`, banco `dka` |
| Kafka | `localhost:9092` |

**Chave do Gemini (opcional).** Os embeddings (vetores que representam o
sentido de cada trecho) vêm do Gemini. Crie uma chave no
[Google AI Studio](https://aistudio.google.com/apikey) e ponha em
`GEMINI_API_KEY` no `.env`. Sem a chave, a aplicação sobe com um embedding
fake e avisa no log: tudo funciona, mas a busca só acha texto idêntico. No
plano gratuito, o Google pode usar o conteúdo enviado pra melhorar os
produtos dele; o corpus da demo é público, e um uso corporativo pediria o
plano pago ([ADR 0007](docs/adr/0007-embedding-gemini.md)).

**API:**

| Método e caminho | O quê |
| --- | --- |
| `POST /v1/documents` | Upload (PDF ou DOCX, até 20 MB); responde na hora com o id e o status. |
| `GET /v1/documents` e `/v1/documents/{id}` | Documentos e status (`QUEUED`, `PROCESSING`, `INDEXED`, `FAILED`). |
| `GET /v1/documents/{id}/chunks` | Trechos de um documento indexado, com as páginas. |
| `POST /v1/search` | Busca semântica: os trechos mais parecidos com a pergunta, com o documento de origem e o score. |

### Demo

O roteiro está em [docs/demo.http](docs/demo.http), pra extensão
[REST Client](https://marketplace.visualstudio.com/items?itemName=humao.rest-client)
do VS Code: upload, acompanhamento do status até `INDEXED`, duplicado,
listagem e os erros (tipo não aceito, arquivo vazio, id inexistente). A
segunda parte mostra o Kafka guardando o pedido enquanto a aplicação está
fora do ar; a terceira, a indexação de verdade, os trechos e a busca
semântica; a quarta, a aplicação derrubada no meio de uma indexação.

O corpus da demo são as Comprehensive Rules de Magic: The Gathering
(veja [docs/visao.md](docs/visao.md)). Baixe o PDF e o DOCX em
<https://magic.wizards.com/en/rules> e salve como
`docs/corpus/comprehensive-rules.pdf` e `docs/corpus/comprehensive-rules.docx`
(a pasta fica fora do git).

As regras completas levam ~9 min pra indexar no plano gratuito e gastam
metade da cota diária. Pra demo do dia a dia, um recorte com as regras
702.1 a 702.22 (habilidades de palavra-chave) indexa em menos de um minuto.
Com o `poppler-utils`:

```bash
pdfseparate -f 146 -l 154 docs/corpus/comprehensive-rules.pdf /tmp/p-%03d.pdf
pdfunite /tmp/p-*.pdf docs/corpus/keyword-abilities-702.pdf
```

As páginas valem pra versão de 06/11/2026 das regras; outra versão pode
deslocar. Confira com `pdftotext -f 146 -l 146 docs/corpus/comprehensive-rules.pdf -`.

Pra começar do zero, `docker compose down -v` apaga os dados do banco, do
Kafka e do storage.

Testes (unitários e de integração com Testcontainers):

```bash
./gradlew build
```

## Organização

O projeto segue *Spec-Driven Development*: cada entrega tem spec, plano e
tarefas em [specs/](specs/), e as decisões ficam em ADRs. Veja
[docs/sdd.md](docs/sdd.md).

## Licença

[MIT](LICENSE). As Comprehensive Rules usadas na demo são da Wizards of the
Coast, não fazem parte do repositório e não estão cobertas por esta licença.
