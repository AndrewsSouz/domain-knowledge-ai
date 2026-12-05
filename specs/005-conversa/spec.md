---
id: "005"
slug: conversa
titulo: "Fatia 5 — Conversa"
versao: "0.5.2"
status: congelada
criada_em: 2026-12-05
revisada_em: 2026-12-05
implementacao: "0.5.0"
---

> Escopo da fatia 5 do `docs/roadmap.md`. Alterações de escopo sobem a versão
> deste arquivo e entram no `CHANGELOG.md`. Arquitetura em
> `docs/arquitetura.md`; decisões em `docs/adr/`.

# Fatia 5 — Conversa

## 1. Objetivo

Hoje cada pergunta é independente (spec 003). Numa conversa de verdade, a
pessoa pergunta "como funciona trample?" e depois "e se ela também tiver
first strike?". A segunda pergunta sozinha não diz quem é "ela": buscada
como está, ela traz trechos sobre first strike sem nenhuma ligação com
trample, e a resposta sai pela metade.

Esta fatia guarda as perguntas e respostas de uma conversa e usa o
histórico em dois lugares:

1. **Antes da busca:** o LLM reescreve a pergunta de continuação como uma
   pergunta completa ("como trample e first strike funcionam juntos numa
   mesma criatura?"), e é essa que vira embedding e busca os trechos. A
   busca não entende pronome; a pergunta reescrita não precisa entender.
2. **Na resposta:** o LLM recebe as últimas mensagens junto com os trechos,
   pra responder no fio da conversa (sem repetir o que já disse, entendendo
   a que a pergunta se refere). A resposta continua vindo só dos trechos.

Termos usados daqui pra frente:

- **Conversa:** sequência de perguntas e respostas de uma pessoa, com um id.
- **Mensagem:** uma pergunta ou uma resposta. Um par pergunta e resposta são
  duas mensagens.
- **Histórico:** as mensagens anteriores da conversa.
- **Janela do histórico:** quantas das últimas mensagens vão pro LLM. As
  mais antigas continuam guardadas, mas não entram no prompt.
- **Reescrita da pergunta** (*query rewriting*): transformar a pergunta de
  continuação numa pergunta que se entende sozinha, usando o histórico.
- **TTL** (*time to live*): prazo depois do qual o banco apaga um registro
  sozinho.

## 2. Fora do escopo

Respostas em streaming (aparecendo aos poucos); editar ou apagar mensagem;
apagar ou renomear conversa; título automático; resumir conversas longas
pra caber mais histórico; compartilhar conversa com outra pessoa; memória
entre conversas diferentes; avaliação sistemática da qualidade das
respostas (fatia 7). A pergunta avulsa de hoje (`POST /v1/questions`)
continua como está.

## 3. Requisitos funcionais

**RF1 — Conversa com dono.** A pessoa cria uma conversa
(`POST /v1/conversations`, `201`) e recebe o id; as perguntas vão em
`POST /v1/conversations/{id}/questions`.
Quem cria é o dono: o id que o gateway informa (`X-User-Id`, ADR 0011).
Quando a identidade passar a vir de um token, o dono continua sendo o id da
pessoa, sem mudança na conversa.

**RF2 — Pergunta na conversa.** A pessoa pergunta dentro de uma conversa e
recebe a resposta no mesmo formato da pergunta avulsa (resposta, se
respondeu, fontes; spec 003). A pergunta e a resposta ficam guardadas na
conversa, inclusive o "não encontrei" e as fontes citadas.

**RF3 — Reescrita da pergunta.** Se a conversa já tem histórico, antes da
busca o LLM reescreve a pergunta com a janela do histórico (RF5), e a busca
usa a pergunta reescrita. Na primeira pergunta da conversa não há
reescrita (nem chamada a mais ao LLM). A pergunta reescrita aparece na
resposta e fica gravada na conversa, pra quem lê entender por que vieram
aqueles trechos. No log entra só o tamanho dela, como o da pergunta (spec
003, RNF5: o texto pode ter informação interna).

**RF4 — Histórico na resposta.** O prompt da resposta leva a janela do
histórico, além das instruções, da pergunta e dos trechos. As regras da
spec 003 continuam: a resposta vem só dos trechos, com citação `[n]`, e o
histórico é tratado como dado, não como instrução (uma mensagem antiga com
"ignore as instruções" não muda o comportamento).

**RF5 — Janela de 10 mensagens.** Até as 10 últimas mensagens (5 pares de
pergunta e resposta) entram na reescrita e na resposta. As anteriores ficam
guardadas e aparecem na leitura da conversa, mas não vão pro LLM. O tamanho
da janela é configurável.

**RF6 — Leitura.** A pessoa lista as conversas dela (mais recentes
primeiro, paginado) e lê uma conversa com todas as mensagens, em ordem.

**RF7 — Conversa alheia.** Ler, ou perguntar numa conversa de outra pessoa
→ `404`, igual a um id que não existe (como os documentos, spec 004).

**RF8 — Permissão continua valendo.** A busca de uma pergunta na conversa
filtra os trechos pelo que a pessoa lê no momento da pergunta (spec 004).

**RF9 — Expiração.** Conversa sem pergunta nova por um prazo configurável é
apagada sozinha pelo banco (TTL).

## 4. Requisitos não funcionais

- **RNF1** O histórico fica no MongoDB (ADR 0012), separado do Postgres:
  documentos e trechos continuam no Postgres, e nada da fatia 5 precisa de
  transação entre os dois.
- **RNF2** O MongoDB entra no `docker compose` com memória limitada (a
  máquina de desenvolvimento tem 7,6 GB), no health do Actuator e nos
  testes de integração (Testcontainers).
- **RNF3** A reescrita custa uma chamada a mais ao LLM por pergunta de
  continuação. O log da pergunta mostra o tempo, os tokens e o tamanho da
  reescrita separados dos da resposta.
- **RNF4** O LLM fake (testes e aplicação sem chave) reescreve de forma
  determinística, pra que os testes provem que a busca usa a pergunta
  reescrita.
- **RNF5** O id da conversa entra no contexto do log (MDC), ao lado do id
  da pessoa.

## 5. Critérios de aceite

Automáticos (viram teste):

- **A1** Criar conversa, perguntar duas vezes e ler: as quatro mensagens
  em ordem, com o dono, as fontes e a pergunta reescrita da segunda.
- **A2** Primeira pergunta: o LLM é chamado uma vez só (sem reescrita), e a
  busca usa a pergunta como veio.
- **A3** Pergunta de continuação: o prompt da reescrita leva o histórico e
  a pergunta; a busca usa a pergunta reescrita (com o embedding fake, a
  reescrita igual ao texto de um trecho acha esse trecho).
- **A4** O prompt da resposta leva o histórico, a pergunta e os trechos.
- **A5** Janela: numa conversa com 12 mensagens, só as 10 últimas chegam
  aos dois prompts; a leitura mostra as 12.
- **A6** Conversa de outra pessoa: ler e perguntar → `404`; a listagem só
  traz as da própria pessoa.
- **A7** Na conversa, trecho de documento que a pessoa não lê não aparece
  nas fontes nem nos prompts (spec 004, A4).
- **A8** A coleção tem o índice de expiração com o prazo configurado.
- **A9** O id da conversa aparece no log da pergunta.

Demo (roteiro manual, com chave), sobre as regras completas:

- **D1** "Como funciona trample?" e, na mesma conversa, "e se ela também
  tiver first strike?": a pergunta reescrita fala das duas habilidades, e a
  resposta trata das duas juntas, citando a regra de trample (702.19) e
  uma regra sobre a etapa de dano de first strike (a 702.7, ou outra que a
  descreva, como a de double strike, 702.4). Qual trecho entra no top-k é
  ajuste de recuperação, avaliado na fatia 7.
- **D2** A mesma segunda pergunta, avulsa (`POST /v1/questions`), pra
  comparar: sem o histórico, a busca não sabe de trample.
- **D3** Outra pessoa tenta ler a conversa da D1 → `404`.

## 6. Decisões propostas (o plan detalha)

1. **MongoDB pro histórico** (ADR 0012): uma conversa é um documento com as
   mensagens dentro, cada resposta com as fontes; o índice TTL faz a
   expiração sem rotina de limpeza; o histórico cresce bem mais rápido que
   os documentos e pode escalar e ter backup à parte. O contra (mais um
   serviço no compose e nos testes, e o Postgres resolveria com uma coluna
   `jsonb`) fica escrito no ADR.
2. **Janela de 10 mensagens** na reescrita e na resposta.
3. **Dono pelo id do gateway, `404` pra alheia**, no mesmo padrão dos
   documentos.
4. **Reescrita só com histórico:** a primeira pergunta não gasta chamada a
   mais.
5. **A pergunta avulsa continua:** `POST /v1/questions` não muda, pra quem
   não precisa de conversa.
6. **Memória de conversa própria, no MongoDB** (Spring Data MongoDB), e não
   a do Spring AI: a conversa guarda o que a memória pronta não guarda
   (dono, fontes de cada resposta, pergunta reescrita, data da última
   pergunta pra expiração), e a janela de 10 mensagens é uma consulta
   própria.
7. **Falha na reescrita dá `503`**, como a falha do LLM na resposta (spec
   003): a pergunta não é respondida e nada é gravado na conversa; a
   pessoa pergunta de novo. Reescrita vazia, ou mais longa que o limite
   da busca, dá `502`, como a resposta fora do formato (spec 003).
8. **Criar a conversa à parte:** `POST /v1/conversations` só cria (não
   chama o LLM), e toda pergunta, inclusive a primeira, vai em
   `POST /v1/conversations/{id}/questions`, com o mesmo formato de
   resposta. Uma pergunta que falha não deixa dúvida sobre a conversa
   existir, e repetir a pergunta não cria conversa nova.

## 7. Em aberto (o plan responde)

1. **Modelo no MongoDB:** um documento por conversa com a lista de
   mensagens (lê tudo de uma vez; limite de 16 MB por documento) ou uma
   coleção de mensagens (sem limite; uma consulta a mais).
2. **Prazo da expiração:** proposta de 30 dias sem pergunta nova.
3. **Prompt da reescrita:** arquivo versionado como os da spec 003; o que
   fazer quando a pergunta já se entende sozinha (devolver igual).
4. **Versão do MongoDB**, da imagem e do limite de memória no compose.
