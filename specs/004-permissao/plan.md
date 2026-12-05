# Plano técnico — Fatia 4, permissão na recuperação (spec 004)

Derivado da spec 004 v0.4.0. Aqui fica o "como"; o "por quê" da identidade
pelo cabeçalho do gateway está no ADR 0011. Nomes de código em inglês.

## 1. Respostas ao §7 da spec

Conferidas no pgvector 0.8.6 do compose, nas regras completas (570
trechos), e nos fontes do Spring Security 7.1.3 (04/12/2026).

1. **Onde guardar os grupos:** coluna `groups text[]` no `document`, com
   índice GIN. O filtro vira `d.uploaded_by = :caller or d.groups &&
   :callerGroups` (`&&` = os dois arrays têm algum elemento em comum), e a
   busca vetorial já faz `JOIN` com o `document` por causa do status: não
   entra tabela nova na consulta. Uma tabela de ligação (`document_group`)
   compensaria se o grupo fosse uma entidade com dados próprios; aqui é só
   um nome que vem do serviço de identidade.
2. **Busca iterativa do pgvector:** `SET LOCAL hnsw.iterative_scan =
   strict_order` na transação da busca. O problema e a solução, medidos
   nas regras completas com um filtro que deixa passar 10 dos 570 trechos e
   o índice HNSW forçado, pedindo os 5 mais parecidos:

   | `hnsw.iterative_scan` | Trechos devolvidos |
   | --- | --- |
   | `off` (padrão) | **1** |
   | `strict_order` | 5 |

   Com `off`, o índice entrega os 40 candidatos do `hnsw.ef_search` e só
   depois o `WHERE` descarta os proibidos: um pós-filtro disfarçado de
   pré-filtro. Com a busca iterativa, o índice continua andando no grafo
   até completar o `limit` ou chegar em `hnsw.max_scan_tuples` (20 mil, o
   padrão, que fica). `strict_order` devolve na ordem exata da distância;
   `relaxed_order` é mais rápido mas pede reordenação no SQL, e no tamanho
   deste projeto a diferença não importa.

   Na mesma medição, **a busca de hoje nem usa o índice**: com 570
   trechos, o Postgres lê a tabela inteira e ordena (busca exata), porque
   sai mais barato. O índice só entra com muito mais trechos, e é aí que o
   filtro passaria a perder resultados. O teste do A5 (§11) força o índice
   (`enable_seqscan = off`, só no teste) e confere o plano de execução.
3. **Onde ler o cabeçalho:** Spring Security, com o
   `RequestHeaderAuthenticationFilter` (pré-autenticação: "alguém na frente
   já autenticou"). Ele traz o tratamento de `401` e a cadeia de filtros, e
   trocar por JWT depois é `oauth2ResourceServer()` na mesma configuração
   (RNF3). O contra, peso e comportamento padrão (CSRF, sessão, usuário
   gerado), é desligado na configuração (§4). Os serviços recebem a pessoa
   como parâmetro (`Caller`), não leem o `SecurityContext`: só `shared`
   conhece o Spring Security, e uma regra do ArchUnit trava isso.

   Achado no fonte: o filtro, por padrão, **lança exceção** quando falta o
   cabeçalho, e lança antes do `ExceptionTranslationFilter`, o que daria
   `500`. Com `exceptionIfHeaderMissing = false`, a requisição segue
   anônima e a regra "`/v1/**` exige autenticação" devolve o `401` pelo
   `AuthenticationEntryPoint`.
4. **Duplicado por dono:** restrição única `(sha256, uploaded_by)` com
   `NULLS NOT DISTINCT` (Postgres 15+; estamos no 18). Sem isso, dois
   `NULL` contam como diferentes e os documentos anteriores à 0.4.0 (sem
   dono) aceitariam o mesmo arquivo duas vezes. O `storage_key` já leva o
   id do documento (`documents/{id}/v{version}/...`): dois envios do mesmo
   arquivo não se sobrescrevem.
5. **Campo `groups` no upload:** `@RequestParam List<String> groups`,
   aceitando campo repetido (`groups=rh`, `groups=financeiro`) e vírgulas
   (`groups=rh,financeiro`). Quem separa as vírgulas é o `GroupNames` (o
   mesmo do cabeçalho), então o resultado não depende de a conversão do
   Spring separar ou não; a T201 confere as duas formas até a resposta.
6. **Grupo padrão:** `todos`, fixo na migration (§5). A migration roda uma
   vez e precisa dar o mesmo resultado em qualquer máquina; configurar o
   nome não ajuda ninguém depois que ela rodou.

## 2. Versões e dependências novas

| Peça | Versão | Pra quê |
| --- | --- | --- |
| `spring-boot-starter-security` | pelo Boot (4.1.3) | Spring Security 7.1.3: a cadeia de filtros, o filtro de pré-autenticação e o `401`. |

Nenhuma dependência de teste nova: os testes mandam os cabeçalhos, como o
gateway faria. A T001 confere se o MockMvc aplica a cadeia de segurança sem
o `spring-boot-starter-security-test`.

## 3. Pacotes e classes

```
shared/
  config/SecurityConfiguration        cadeia de filtros: cabeçalho, 401, rotas abertas, sem sessão
  config/GatewayProperties            nomes dos cabeçalhos (gateway.*)
  config/WebConfiguration             registra o CallerArgumentResolver
  model/Caller                        quem chama: id e grupos (normalizados)
  util/GroupNames                     normalização dos grupos (cabeçalho e upload)
  security/GatewayHeaderAuthenticationFilter  lê X-User-Id (vazio ou > 100 caracteres = sem identidade)
  security/GatewayGroupsDetailsSource lê X-User-Groups e põe os grupos como authorities
  security/CallerArgumentResolver     controller recebe Caller pronto
  security/GatewayAuthenticationEntryPoint  401 em Problem Details
  observability/LogContext            chaves do MDC (documentId, userId); vem de shared.util
  observability/UserLogContextFilter  id da pessoa no MDC durante a requisição (RNF2)
document/
  model/Document                      + groups; isReadableBy(Caller)
  model/DocumentResponse              + uploadedBy, groups (RF7)
  repository/DocumentRepository       listagem com o filtro de leitura (SQL nativo)
  service/DocumentQueryService        getReadable(id, caller) → 404; list(caller, ...);
                                      findBySha256AndOwner (duplicado por dono)
ingestion/
  controller/DocumentUploadController + groups, Caller
  exception/GroupNotAllowedException  grupo fora dos da pessoa (403)
  exception/InvalidGroupsException    mais de 20 grupos ou nome longo (400)
  model/UploadRequest                 + caller, groups
  service/DocumentUploadService       valida os grupos; duplicado por dono
indexing/
  service/ChunkQueryService           findByDocument e findSimilar com o Caller
  repository/ChunkRepository          pré-filtro + busca iterativa (§8)
retrieval/, chat/                     search, findRelevant e answer recebem o Caller
src/main/resources/db/migration/
  V3__document_groups.sql             §5
```

Dois papéis novos na tabela do `docs/sdd.md`:

- **`security`**: a identidade de quem chama (leitura dos cabeçalhos,
  `401`, resolvedor do `Caller`).
- **`observability`**: contexto de log, hoje o MDC. O `LogContext` sai de
  `shared.util`, onde estava deslocado (não é utilitário genérico, é o
  contexto que vai em cada linha de log); métricas e tracing (fatia 7)
  entram aqui.

O `handler` continua só com a tradução de erro em resposta HTTP
(`ApiExceptionHandler`), e as exceções ficam em `exception`. A
`SecurityConfiguration` e o `GatewayProperties` ficam em `config`, como
toda `@Configuration` (regra que o `ArchitectureTest` já tem), no mesmo
padrão do Kafka: configuração em `config`, adaptador no papel dele.

Regra nova no `ArchitectureTest`: `org.springframework.security..` só em
`shared.security` e `shared.config` (RNF3: trocar cabeçalho por JWT não
toca nos domínios). A lista de papéis do teste ganha `security` e
`observability`.

## 4. Identidade (RF1, RNF2, RNF3)

```java
http
    .csrf(csrf -> csrf.disable())                      // API sem cookie de sessão
    .sessionManagement(s -> s.sessionCreationPolicy(STATELESS))
    .addFilter(headerFilter)                           // RequestHeaderAuthenticationFilter
    .authorizeHttpRequests(auth -> auth
        .requestMatchers("/actuator/**", "/error").permitAll()
        .requestMatchers("/v1/**").authenticated()
        .anyRequest().denyAll())
    .exceptionHandling(e -> e.authenticationEntryPoint(entryPoint));
```

- **`headerFilter`:** `principalRequestHeader` = `gateway.user-header`,
  `exceptionIfHeaderMissing = false` (§1 item 3), e o
  `GatewayGroupsDetailsSource` como fonte de detalhes. Ele devolve um
  `PreAuthenticatedGrantedAuthoritiesWebAuthenticationDetails` com os
  grupos; o `PreAuthenticatedAuthenticationProvider` com o
  `PreAuthenticatedGrantedAuthoritiesUserDetailsService` (os dois do
  próprio Spring Security) monta a autenticação com eles. Com esse
  provider como bean, o Boot não cria o usuário com senha gerada.
- **`/error` aberto:** sem isso, um erro dentro de uma requisição
  autenticada vira `401` no despacho pra página de erro do Boot.
- **Normalização dos grupos:** `trim`, minúsculas (`Locale.ROOT`), sem
  vazios e sem repetidos. Vale no cabeçalho e no upload. `X-User-Id` com
  mais de 100 caracteres → `401` (identidade inválida), como se faltasse.
- **`Caller`:** `record Caller(String id, Set<String> groups)`, montado
  pelo `CallerArgumentResolver` a partir da autenticação. Controller
  declara `Caller caller` como parâmetro; daí pra baixo, parâmetro
  explícito.
- **MDC:** o `UserLogContextFilter` põe `userId` no MDC e tira no fim da
  requisição (`LogContext.userId`). É um filtro comum (`OncePerRequestFilter`),
  registrado **depois** da cadeia do Spring Security, e lê a pessoa por
  `request.getUserPrincipal()`, da API de Servlet: o Spring Security
  embrulha a requisição depois de autenticar, e esse método passa a
  devolver quem foi autenticado. Não importa nada do Spring Security, e
  trocar o cabeçalho por JWT não o afeta. Padrão do log:
  `%5p [user] [documentId]`, cada um só quando existe. O consumidor do
  Kafka não tem pessoa (indexa pra todos, RNF4).

## 5. Modelo de dados (`V3__document_groups.sql`)

```sql
alter table document add column groups text[] not null default '{}';
-- Documentos anteriores à 0.4.0 (sem dono): visíveis ao grupo padrão (RF8).
update document set groups = '{todos}' where uploaded_by is null;
create index idx_document_groups on document using gin (groups);
create index idx_document_uploaded_by on document (uploaded_by);

alter table document drop constraint uk_document_sha256;
alter table document add constraint uk_document_sha256_uploaded_by
    unique nulls not distinct (sha256, uploaded_by);
```

- `uploaded_by` continua aceitando nulo (documentos antigos); upload novo
  sempre preenche.
- No `Document`, `groups` mapeado como `List<String>` (o Hibernate 7 mapeia
  array do Postgres sem tipo extra; a T101 confere). Criação continua pelo
  `Document.received(...)`, agora com dono e grupos.
- `DocumentLifecycle.SHA256_UNIQUE_CONSTRAINT` passa a
  `uk_document_sha256_uploaded_by` (é por ele que a aplicação reconhece o
  duplicado na corrida entre dois envios).

## 6. Upload (RF2, RF6, RF7)

1. Controller recebe `file`, `title`, `groups` e o `Caller`.
2. Grupos normalizados (§4); mais de 20, ou nome com mais de 100
   caracteres → `400`.
3. Grupo que o `Caller` não tem → `GroupNotAllowedException` → `403`,
   dizendo qual. Antes de calcular o hash ou gravar qualquer coisa.
4. Duplicado: `findBySha256AndUploadedBy(sha256, caller.id())`. Do mesmo
   dono → o comportamento de hoje (`200`, mesmo id; volta pra fila se
   falhou), **sem mudar os grupos**. De outra pessoa não é procurado: vira
   documento novo.
5. `NewDocument` com `uploadedBy = caller.id()` e os grupos.

O evento do Kafka não muda (RNF4): a indexação não sabe de permissão.

## 7. Leitura (RF5)

- `Document.isReadableBy(Caller)`: `caller.id().equals(uploadedBy)` ou
  algum grupo em comum. É a mesma regra do SQL (§8); os dois lados têm
  teste com os mesmos casos.
- `DocumentQueryService.getReadable(id, caller)`: não achou ou não lê →
  `DocumentNotFoundException` (`404`). O `getById(id)` sem `Caller` fica
  pro uso interno (indexação).
- Listagem: SQL nativo no `DocumentRepository`, com o filtro do status
  opcional e o de leitura, paginado (com `countQuery`).
- `GET /v1/documents/{id}/chunks`: o `ChunkQueryService.findByDocument`
  passa a usar o `getReadable`.

## 8. Busca com pré-filtro (RF4, RNF1)

```sql
select ... from chunk c
  join document d on d.id = c.document_id and d.version = c.document_version
 where d.status = 'INDEXED' and c.embedding_model = :model
   and (d.uploaded_by = :callerId or d.groups && :callerGroups)
 order by c.embedding <=> cast(:query as vector)
 limit :limit
```

- `ChunkRepository.findSimilar` roda numa transação só de leitura e, antes
  da consulta, `set local hnsw.iterative_scan = strict_order`. O `SET
  LOCAL` vale só naquela transação: nada muda pro resto do banco, e não
  depende de configuração do servidor.
- `:callerGroups` vai como `String[]`, com `cast(... as text[])` (o driver
  do Postgres manda `varchar[]`; §14). Pessoa sem grupo → array vazio, e `&&` com
  vazio é falso: só os documentos dela.
- O `retrieval` passa o `Caller` adiante (`search(request, caller)`,
  `findRelevant(question, topK, caller)`); o `chat` também
  (`answer(request, caller)`).

## 9. API

- Cabeçalhos `X-User-Id` e `X-User-Groups` em todo `/v1/**`.
- `POST /v1/documents`: campo `groups` (opcional, repetido ou com
  vírgulas).
- Resposta de documento com `uploadedBy` e `groups`.
- Erros novos em Problem Details: `401` "Requisição sem identificação"
  (falta ou inválido o `X-User-Id`); `403` "Grupo não permitido" (upload
  com grupo que a pessoa não tem, dizendo qual).

## 10. Configuração

```yaml
gateway:
  # Postos pelo gateway depois de autenticar (ADR 0011).
  user-header: X-User-Id
  groups-header: X-User-Groups
```

## 11. Testes

| Critério | Tipo | Como |
| --- | --- | --- |
| A1 | Integração | `ApiClient.anonymous`: cada endpoint de `/v1` → `401` em Problem Details; `/actuator/health` → `200`, e sem os detalhes da infraestrutura mesmo com identidade (`show-details: never`; com `when-authorized`, qualquer `X-User-Id` bastaria). Erro dentro de requisição autenticada continua com o status certo (não `401`). |
| A2 | Integração | Upload com grupo que a pessoa tem → `202` com dono e grupos; com grupo que ela não tem → `403` com o nome, e nada no banco, no storage nem no tópico. `groups` repetido e com vírgulas dão o mesmo resultado. |
| A3 | Integração | Duas pessoas, documentos de grupos diferentes: listagem, `GET` por id e trechos mostram só o que cada uma lê; o alheio dá `404`. |
| A4 | Integração | Busca e pergunta: trecho de documento alheio com o mesmo vetor da pergunta não aparece nos resultados nem no prompt do `ScriptedChatModel`. |
| A5 | Integração (repositório) | Documento grande (200 trechos) de um grupo que a pessoa não lê, com vetores perto da pergunta, e um pequeno (3 trechos) que ela lê, mais longe que todos os do grande. Na mesma transação do teste: `enable_seqscan = off`, `enable_sort = off` e `hnsw.ef_search = 10`. A busca devolve os 3 trechos do pequeno, em ordem; o `EXPLAIN` da mesma consulta mostra `Index Scan using idx_chunk_embedding`; e, como controle, a mesma consulta com `hnsw.iterative_scan = off` devolve menos de 3 (prova que o teste exercita o problema). Achados da T401: só o `enable_seqscan = off` não força o HNSW (o Postgres vai pelo índice do documento e ordena: busca exata), por isso o `enable_sort = off`; e os vetores ficam num arco do mesmo plano, porque vetor quase perpendicular a todo o resto fica sem caminho de chegada no grafo do HNSW, e nem a busca iterativa o acha. Achado da T402 (falha intermitente na suíte inteira): o grafo guarda, até o vacuum, os trechos que os outros testes apagaram, e com `ef_search` 10 o controle deixava de ser previsível; o teste reconstrói o índice (`reindex`) depois de inserir os trechos, e confere o plano do controle também. |
| A6 | Integração | Mesmo arquivo: mesmo dono → `200`, mesmo id; outra pessoa → `202`, outro id, dois objetos no storage. |
| A7 | Unitário | Normalização (`" RH "` → `rh`, vazios e repetidos fora) e `Document.isReadableBy` (dono, grupo em comum, sem grupo, documento antigo no `todos`). |
| A8 | Integração | Linha de log de uma requisição com `[user]` (captura de saída, como o teste de observabilidade da fatia 1). |
| Migration | Integração | Documento inserido como na 0.3.0 (sem dono) fica no grupo `todos` depois da V3; o mesmo arquivo duas vezes sem dono é barrado. |
| ArchUnit | Unitário | `org.springframework.security..` só em `shared.security` e `shared.config`; `security` na lista de papéis. |

- **Cabeçalhos nos testes que já existem:** os testes de integração fazem
  HTTP de verdade com `RestClient`, e o `support/ApiClient` monta o cliente
  com uma identidade padrão (`test-user`, grupo `todos`);
  `ApiClient.as(port, pessoa, grupos...)` pros testes de permissão e
  `ApiClient.anonymous(port)` pro A1. As fixtures de documento ganham dono
  e grupos.
- Os `@WebMvcTest` importam o `support/WebMvcGatewayIdentity`: a
  `SecurityConfiguration` (o recorte não a carrega sozinho) e um
  `MockMvcBuilderCustomizer` com a identidade padrão em toda requisição. O
  cabeçalho mandado pelo teste vale sobre o padrão (a T001 confere com um
  `401` no recorte).

## 12. Ordem de trabalho (base do `tasks.md`)

| Bloco | Tasks |
| --- | --- |
| T0 Identidade | T001 starter, `SecurityConfiguration`, `GatewayProperties`, leitura e normalização dos cabeçalhos, entry point do `401`, identidade padrão nos testes que já existem, papel `security`, regra do ArchUnit (A1, A7 normalização); T002 `Caller`, resolvedor, `LogContext` pra `shared.observability` (papel novo), filtro do MDC (A8). |
| T1 Dados | T101 migration V3, `Document` com grupos e `isReadableBy`, `DocumentResponse` com dono e grupos (A7, migration). |
| T2 Envio | T201 `groups` no upload, `403`, duplicado por dono (A2, A6). |
| T3 Leitura | T301 listagem, `GET` e trechos filtrados, `404` (A3). |
| T4 Busca | T401 pré-filtro e busca iterativa no `ChunkRepository` (A5); T402 `Caller` no `retrieval` e no `chat` (A4). |
| T5 Demo e fechamento | T501 documento dos organizadores (script, como as fixtures) e parte 6 do `demo.http`; T502 D1 e D2; T503 docs, versão 0.4.0. |

## 13. Operação e demo

- **Documento da D1:** um PDF de uma página gerado por script (como as
  fixtures da fatia 2), com uma informação que as regras não têm: a
  premiação e o horário de um torneio da loja. Fica em
  `src/test/resources/fixtures/` (texto próprio, sem direito de terceiros).
- **Parte 6 do `demo.http`:** três identidades (só `todos`;
  `todos,organizadores`; ninguém), o upload do documento só pra
  `organizadores`, a listagem de cada uma, a mesma pergunta pelas três, e o
  `401` sem cabeçalho.
- As regras completas continuam no banco: a V3 põe o grupo `todos` nelas,
  sem reindexar.

## 14. Riscos

- **Teto da busca iterativa:** quem lê muito pouco num banco muito grande
  pode passar dos 20 mil trechos visitados e receber menos de *k*. No
  tamanho deste projeto não acontece; em escala, a saída é índice parcial ou
  partição por grupo (backlog, com a medição de agora como referência).
- **O Postgres escolher outro caminho:** com filtro muito seletivo, ele
  pode trocar o HNSW pela busca exata (como já faz hoje com 570 trechos).
  O resultado continua certo; só o desempenho muda. O A5 força o índice
  pra testar o caso difícil.
- **Cabeçalho forjado:** a aplicação exposta sem o gateway confia em
  qualquer cabeçalho. Está no ADR 0011 e no README; a demo roda local.
- **Ordem do filtro do MDC:** se ele rodar antes da cadeia do Spring
  Security, a `getUserPrincipal()` ainda vem vazia e o log sai sem a
  pessoa, sem erro nenhum. Registrado como bean sem ordem, o Boot o põe
  por último, depois da cadeia; o A8 confere pela linha de log.
- **Comportamento padrão do Spring Security:** usuário com senha gerada,
  CSRF, sessão, `/error`. Conferidos na T001. Achado na revisão depois do
  bloco T2: com o cabeçalho, a requisição conta como autenticada também no
  Actuator, e o `show-details: when-authorized` do health passava a mostrar
  os detalhes da infraestrutura pra qualquer `X-User-Id`. Virou `never`,
  com teste.
- **Mapeamento do array:** `List<String>` ↔ `text[]` no Hibernate
  funciona com `@JdbcTypeCode(SqlTypes.ARRAY)` (conferido na T101). No
  `JdbcClient` (T401), o Spring só expande em `?, ?, ?` o que é
  `Iterable`; o `String[]` vai como um valor só, e o driver do Postgres o
  manda como `varchar[]`. O `&&` pede os dois lados do mesmo tipo: daí o
  `cast(:callerGroups as text[])`, na busca e na listagem.
- **Duplicado por dono gasta cota:** o mesmo arquivo enviado por duas
  pessoas é indexado duas vezes. Aceito (spec 004, RF6).
- **Testes que já existem:** todos passam a precisar de identidade. A
  identidade padrão no `@IntegrationTest` evita mexer em cada um; o risco
  é um teste de permissão esquecer de sobrescrever e passar pelo motivo
  errado. Os de permissão usam identidades que não estão no `todos`.
