---
id: "004"
slug: permissao
titulo: "Fatia 4 — Permissão na recuperação"
versao: "0.4.1"
status: congelada
criada_em: 2026-12-04
revisada_em: 2026-12-05
implementacao: "0.4.0"
---

> Escopo da fatia 4 do `docs/roadmap.md`. Alterações de escopo sobem a versão
> deste arquivo e entram no `CHANGELOG.md`. Arquitetura em
> `docs/arquitetura.md`; decisões em `docs/adr/`.

# Fatia 4 — Permissão na recuperação

## 1. Objetivo

Cada pessoa só recebe resposta montada com trechos de documentos que ela
pode ler. Hoje qualquer pergunta enxerga todos os documentos indexados:
numa empresa, uma pergunta sobre "bônus" poderia trazer trechos da planilha
de remuneração do RH.

No RAG, esconder a fonte depois não resolve. O LLM resume o que recebe: se
um trecho proibido entrou no prompt, o conteúdo já está na resposta. Por
isso o filtro de permissão fica **na busca vetorial**, antes do top-k e
antes do LLM, e não na resposta.

A aplicação **não autentica ninguém**. Ela roda atrás de um gateway que já
autenticou a pessoa e repassa quem ela é e de quais grupos participa em
cabeçalhos HTTP. Login, senha, cadastro de usuários e limite de requisições
por usuário são do gateway e do serviço de identidade (`docs/visao.md`,
fora de escopo).

Termos usados daqui pra frente:

- **Autenticação:** descobrir quem é a pessoa (login, token). Fica fora
  desta aplicação.
- **Autorização:** decidir o que essa pessoa pode fazer ou ver. É o que esta
  fatia faz, só pra leitura de documentos.
- **Gateway:** o serviço na frente da aplicação por onde passam todas as
  requisições; autentica e repassa a identidade.
- **Grupo:** nome que reúne pessoas (`rh`, `financeiro`, `todos`). Vem do
  serviço de identidade; a aplicação não cadastra grupo nenhum.
- **Dono:** quem enviou o documento.
- **Pré-filtro e pós-filtro:** filtrar os trechos permitidos *dentro* da
  busca (pré) ou *depois* de achar os *k* mais parecidos (pós). O pós-filtro
  devolve menos de *k* trechos quando parte deles é proibida, e o
  usuário perde trechos bons que poderia ler.

## 2. Fora do escopo

Autenticação e limite de requisições por usuário (gateway); papéis como
"administrador vê tudo"; mudar os grupos de um documento depois do envio;
apagar documento; permissão diferente por trecho do mesmo documento
(o trecho herda a do documento); download do arquivo original; um gateway
de verdade no `docker compose` (a demo manda os cabeçalhos direto).

## 3. Requisitos funcionais

**RF1 — Identidade pelo cabeçalho.** Toda requisição à API traz dois
cabeçalhos, postos pelo gateway:

- `X-User-Id`: o identificador da pessoa (até 100 caracteres);
- `X-User-Groups`: os grupos dela, separados por vírgula (pode faltar ou
  vir vazio: pessoa sem grupo nenhum).

Sem `X-User-Id` (ou em branco) → `401`: a requisição não passou pelo
gateway. Nomes de grupo são comparados sem diferenciar maiúsculas e
ignorando espaços nas pontas. Os nomes dos dois cabeçalhos são
configuráveis. Os endpoints do Actuator (`/actuator/**`) não pedem
identidade: são chamados pela infraestrutura, não por pessoas.

**RF2 — Grupos no envio.** O upload (`POST /v1/documents`) ganha o campo
opcional `groups` (lista de nomes) com os grupos que podem ler o documento.
Quem envia vira o dono. Só pode dar acesso a grupos de que participa:
grupo fora da lista dele → `403` dizendo qual. Sem `groups`, o documento é
visível só pro dono. Até 20 grupos por documento, cada nome com até 100
caracteres.

**RF3 — Quem lê.** Uma pessoa lê um documento se é o dono ou se participa
de pelo menos um dos grupos do documento.

**RF4 — Filtro na busca.** `POST /v1/search` e `POST /v1/questions` só
consideram trechos de documentos que a pessoa lê. O filtro fica na consulta
ao banco (pré-filtro): o top-k é dos *k* trechos mais parecidos **entre os
permitidos**. Uma pessoa que só lê um documento pequeno, num banco com
documentos grandes que ela não lê, recebe os trechos do pequeno.

**RF5 — Filtro na leitura.** `GET /v1/documents` lista só os documentos que
a pessoa lê. `GET /v1/documents/{id}` e `GET /v1/documents/{id}/chunks` de
um documento que ela não lê → `404`, igual a um id que não existe: a
resposta não confirma que o documento existe.

**RF6 — Duplicado não cruza permissão.** Hoje o mesmo arquivo enviado de
novo devolve o documento existente (`200`, mesmo id). Com permissão, isso
vazaria o id e os metadados de um documento de outra pessoa. O duplicado
passa a valer **por dono**: o mesmo arquivo enviado pelo mesmo dono devolve
o existente (sem mudar os grupos); enviado por outra pessoa, vira outro
documento, com os próprios grupos e a própria indexação.

**RF7 — Resposta com o dono e os grupos.** As respostas de documento
(`GET` e upload) passam a mostrar o dono e os grupos.

**RF8 — Documentos anteriores.** Documentos enviados antes da 0.4.0 não
têm dono nem grupos. A migration dá a eles um grupo padrão (`todos`) pra
que continuem visíveis a quem o gateway puser nesse grupo, sem reindexar.

## 4. Requisitos não funcionais

- **RNF1** A busca com filtro continua usando o índice vetorial (HNSW), e
  o filtro não faz o top-k perder trechos permitidos (RF4).
- **RNF2** O id da pessoa entra no contexto do log (MDC), ao lado do id do
  documento: cada linha de log de uma requisição diz quem pediu. Os grupos
  não entram (podem ser muitos).
- **RNF3** A leitura dos cabeçalhos fica num lugar só. Trocar o cabeçalho
  por um token JWT validado pela aplicação muda essa peça e a
  configuração, sem mexer nos domínios.
- **RNF4** A indexação não muda: o consumidor do Kafka indexa tudo, e o
  filtro vale na leitura. Mudar os grupos de um documento (backlog) não
  exige reindexar.
- **RNF5** Sem dependência nova de segurança além do necessário pra ler
  cabeçalho e devolver `401`/`403` em Problem Details.

## 5. Critérios de aceite

Automáticos (viram teste):

- **A1** Requisição sem `X-User-Id` → `401` em todos os endpoints de
  `/v1`; `/actuator/health` responde sem cabeçalho.
- **A2** Upload com `groups` em que a pessoa participa → `202`, com dono e
  grupos na resposta. Com um grupo de que ela não participa → `403`
  dizendo qual, e nada é gravado nem publicado.
- **A3** Duas pessoas, documentos com grupos diferentes: a listagem, o
  `GET` por id e os trechos de cada uma mostram só o que ela lê; o
  documento alheio dá `404`.
- **A4** Busca e pergunta: o trecho de um documento que a pessoa não lê
  nunca aparece nos resultados nem no prompt que chegou ao LLM (LLM fake
  que guarda o prompt, como no A1 da spec 003).
- **A5** Pré-filtro (RF4, RNF1): banco com um documento grande que a
  pessoa não lê e um pequeno que ela lê → a busca devolve os trechos do
  pequeno, com o mesmo *k* pedido (ou todos, se forem menos que *k*),
  usando o índice HNSW.
- **A6** O mesmo arquivo: pelo mesmo dono → `200` com o mesmo id; por
  outra pessoa → `202` com outro id.
- **A7** Grupos comparados sem diferenciar maiúsculas (`RH` no cabeçalho lê
  o documento do grupo `rh`).
- **A8** O id da pessoa aparece no log da requisição (RNF2).

Demo (roteiro manual, com chave), sobre as regras completas, que depois da
migration ficam no grupo `todos`:

- **D1** Um documento pequeno e próprio (gerado por script, como as
  fixtures) enviado só pro grupo `organizadores`, com uma informação que
  as regras não têm. A mesma pergunta sobre ela: quem está em
  `organizadores` recebe a resposta citando o documento; quem só está em
  `todos` recebe "não encontrei". Pra essa pessoa, o documento nem entra
  na busca; o "não encontrei" sai do limiar de similaridade (sem chamar o
  LLM) ou do próprio LLM, que recebe só trechos das regras e diz que eles
  não respondem. Qual dos dois depende de quanto o trecho mais parecido
  das regras chega perto do limiar, e a permissão não depende disso.
- **D2** A pergunta da D1 da fatia 3 ("como funciona trample?") continua
  funcionando pra quem está em `todos`.

## 6. Decisões propostas (o plan detalha)

1. **Identidade e grupos por cabeçalho do gateway**, sem autenticação na
   aplicação. Vira ADR 0011, com o risco de frente: exposta sem o gateway,
   qualquer um forja o cabeçalho. A aplicação só pode ser alcançada pelo
   gateway (rede), e isso fica escrito.
2. **Permissão no documento, filtro no SQL:** grupos do documento numa
   estrutura que o `JOIN` da busca vetorial filtra (ADR 0008 já previa o
   filtro como `JOIN`).
3. **Pré-filtro com a busca iterativa do pgvector** (0.8, já no compose)
   pra que o índice HNSW continue devolvendo *k* trechos com filtro.
4. **`404` e não `403`** pra documento alheio: não confirma que existe.
5. **Duplicado por dono:** prefere guardar e indexar o mesmo arquivo duas
   vezes a vazar a existência de um documento entre pessoas.
6. **Grupo padrão `todos`** pros documentos anteriores à 0.4.0.

## 7. Em aberto (o plan responde)

1. **Onde guardar os grupos do documento:** tabela de ligação
   (`document_group`) ou coluna de array (`text[]`) com índice GIN e o
   operador de interseção (`&&`). O que deixa o SQL da busca mais simples
   e o índice HNSW em uso.
2. **Busca iterativa do pgvector:** `hnsw.iterative_scan` (`strict_order`
   ou `relaxed_order`), `hnsw.max_scan_tuples`, e como ligar por consulta
   (`SET LOCAL` na transação). Como provar no teste que o índice foi usado
   (plano de execução) com poucos dados, quando o Postgres prefere ler a
   tabela inteira.
3. **Onde ler o cabeçalho:** filtro do Spring Security
   (`PreAuthenticatedAuthenticationProvider`) ou um filtro/resolvedor
   próprio sem Spring Security (RNF5). Em que papel de pacote fica (tabela
   do `docs/sdd.md`) e como os serviços recebem a pessoa (parâmetro
   explícito ou contexto da requisição).
4. **Duplicado por dono:** a restrição única passa de `sha256` pra
   `(sha256, uploaded_by)`; e o `storage_key` já usa o id do documento,
   então dois envios do mesmo arquivo não se sobrescrevem no storage.
5. **Formato do campo `groups` no upload multipart:** um campo repetido
   (`groups=rh&groups=financeiro`) ou um campo só com vírgulas.
6. **Nome do grupo padrão** (`todos`) fixo na migration ou configurável.
