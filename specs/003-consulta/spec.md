---
id: "003"
slug: consulta
titulo: "Fatia 3 — Consulta RAG"
versao: "0.3.3"
status: congelada
criada_em: 2026-12-04
revisada_em: 2026-12-04
implementacao: "0.3.0"
---

> Escopo da fatia 3 do `docs/roadmap.md`. Alterações de escopo sobem a versão
> deste arquivo e entram no `CHANGELOG.md`. Arquitetura em
> `docs/arquitetura.md`; decisões em `docs/adr/`.

# Fatia 3 — Consulta RAG

## 1. Objetivo

Responder uma pergunta em linguagem natural **com base só nos documentos
indexados, citando as fontes**. A busca semântica da fatia 2
(`POST /v1/search`) já acha os trechos mais parecidos com a pergunta; esta
fatia filtra os que são relevantes de verdade, monta um prompt com eles e
pede a resposta a um LLM. Sem trecho relevante, o sistema diz que não
encontrou, sem chamar o LLM.

É a primeira versão demonstrável do produto: a pergunta e a resposta com
as fontes, pela API.

Termos usados daqui pra frente:

- **LLM (*large language model*):** o modelo que gera texto; aqui, o Gemini
  Flash ou o `gpt-oss-120b` no Groq. Não sabe nada dos documentos da empresa: só vê o que vai no prompt.
- **Prompt:** o texto enviado ao LLM. Tem duas partes: as **instruções de
  sistema** (*system prompt*: como se comportar, o que pode e o que não pode)
  e a **mensagem do usuário** (a pergunta, junto com os trechos).
- **RAG (*retrieval-augmented generation*):** buscar os trechos primeiro e
  mandar ao LLM só eles, em vez de esperar que o modelo saiba a resposta.
- **Alucinação:** resposta que parece certa mas não vem de lugar nenhum.
  O RAG reduz, não elimina; as instruções e as fontes deixam conferível.
- **Limiar de similaridade:** score mínimo pra um trecho entrar no prompt.
  A busca sempre devolve *k* trechos, mesmo quando nenhum tem a ver com a
  pergunta; o limiar corta os que não têm.
- **Saída estruturada (*structured output*):** o LLM responde num formato
  definido (aqui, um JSON com o texto e as fontes citadas), que a aplicação
  converte num objeto, em vez de texto livre.
- **Temperatura:** quanto o modelo varia as palavras escolhidas. Baixa =
  respostas mais previsíveis e presas ao contexto.
- **Token:** pedaço de palavra que o modelo conta; limites e cotas são em
  tokens e requisições.

## 2. Fora do escopo

Histórico de conversa (cada pergunta é independente; memória de chat fica
no backlog), resposta em streaming (backlog), permissão por documento
(fatia 4), avaliação sistemática da qualidade das respostas (fatia 5),
reranking e busca híbrida (backlog), cache de pergunta repetida (backlog).

## 3. Requisitos funcionais

**RF1 — Pergunta.** `POST /v1/questions` com `question` (texto) e `topK`
(opcional, padrão e máximo configuráveis). As mesmas regras da busca:
`question` vazia ou com mais de 2.000 caracteres → `400`; `topK` fora da
faixa → `400` dizendo o máximo.

**RF2 — Recuperação.** Reaproveita a busca da fatia 2: a pergunta vira
embedding (marcada como pergunta) e o banco devolve os *k* trechos mais
parecidos, só de documentos `INDEXED` e do mesmo modelo de embedding.

**RF3 — Limiar.** Trecho com score abaixo do limiar configurável não entra
no prompt. O valor inicial sai das medições da fatia 2 com o
`gemini-embedding-2`: pergunta relacionada ~0,70–0,85, mesmo assunto sem
ser a resposta ~0,60–0,65, sem relação ~0,48, e pergunta em português ~0,08
abaixo da mesma em inglês (as regras estão em inglês). Começou em 0,60 e
ficou em **0,65** depois da calibragem (D2, plan §12): nas regras
completas, as perguntas do mesmo assunto que as regras não respondem
ficaram em 0,59–0,64 e as relacionadas a partir de 0,68. O número vale pra
esse modelo de embedding: trocar de modelo exige recalibrar.

**RF4 — Sem contexto, sem LLM.** Nenhum trecho acima do limiar → resposta
`200` dizendo que não encontrou a informação nos documentos, com a lista de
fontes vazia e um indicador de que não houve resposta. O LLM não é
chamado: não inventa resposta e não gasta cota.

**RF5 — Prompt.** As instruções de sistema dizem ao LLM pra:

1. responder **só** com base nos trechos enviados;
2. citar o número de cada trecho usado (`[1]`, `[2]`...);
3. dizer que não sabe quando os trechos não respondem a pergunta, em vez
   de completar com conhecimento próprio;
4. responder na língua da pergunta, mesmo que os trechos estejam em outra.
   Pergunta que se escreve igual em português e em espanhol ("como
   funciona trample?") é respondida em português: na D1, o Groq respondeu
   essa em espanhol.

Cada trecho vai numerado, com o título do documento e as páginas. O texto
das instruções fica num arquivo versionado, fora do código Java.

**RF6 — Resposta com fontes.** A resposta traz o texto e as **fontes
citadas pelo LLM**: documento (id e título), índice do trecho, páginas,
score e o texto do trecho. O LLM devolve a resposta em formato
estruturado (texto + números dos trechos usados); número que não
corresponde a nenhum trecho enviado é descartado. Se o LLM disser que os
trechos não respondem, a resposta sai como no RF4 (sem resposta), mesmo
com trechos acima do limiar.

**RF7 — Limites do LLM.** Os planos gratuitos são apertados: o Gemini
Flash limita a 5 requisições por minuto e **20 por dia** (AI Studio,
04/12/2026); o Groq, a 30 por minuto, 1.000 por dia e 8 mil tokens por
minuto no `gpt-oss-120b`. Uma pergunta é uma requisição só:

- limite por minuto (`429`) com espera curta (até um teto configurável,
  ~5 s): espera e tenta de novo **uma vez**;
- espera maior que o teto: `503` com `Retry-After` em segundos. É `503`, e
  não `429`, porque quem estourou o limite foi o projeto no provedor, não o
  cliente da API; o `429` fica reservado pro limite por usuário da própria
  API (fatia 4);
- cota do dia esgotada: `503` dizendo isso, sem esperar;
- provedor fora do ar ou sem responder no tempo: `503`;
- resposta do LLM fora do formato estruturado: `502` (o provedor respondeu,
  mas não o que foi pedido).

Nenhuma repetição além da do primeiro item, nem a dos SDKs dos provedores:
com 20 por dia, repetir é gastar a cota de amanhã.

**RF8 — Provedor por variável.** O provedor do LLM é escolhido por uma
variável (`AI_CHAT_PROVIDER`, plan §6): `google-genai` (Gemini) ou
`openai` (qualquer API compatível com a da OpenAI; aqui, o Groq). Sem ela, a aplicação sobe com um LLM fake
determinístico e avisa no log, como o embedding sem chave (ADR 0006). O
fake responde citando o primeiro trecho recebido; serve pra testar o
encanamento, não a qualidade. Provedor escolhido sem a chave dele não
sobe: a subida falha dizendo que falta a chave, em vez de cair no fake
calado.

## 4. Requisitos não funcionais

- **RNF1** Nenhum teste chama o Gemini; o `./gradlew build` continua sem
  rede externa e sem chave.
- **RNF2** A mesma `GEMINI_API_KEY` serve ao embedding e ao LLM do Gemini;
  o Groq usa a `GROQ_API_KEY`.
- **RNF3** Um modelo de embedding só na aplicação: o do adaptador próprio
  (ADR 0007). A autoconfiguração de embedding do Spring AI fica desligada.
- **RNF4** Modelo do LLM, temperatura, limiar, top-k e o teto de espera
  configuráveis por propriedade.
- **RNF5** Log de cada pergunta com o tempo de cada etapa (embedding,
  busca, LLM), quantos trechos passaram do limiar, tokens gastos e se houve
  resposta. **O texto da pergunta não vai pro log** (pode ter informação
  interna da empresa); vai o tamanho.
- **RNF6** Trocar o provedor do LLM é trocar a dependência e as
  propriedades, sem mexer nos domínios `retrieval` e `chat` (ADR 0010). O
  que é de um provedor só fica em `infrastructure/ai`: em especial a leitura do erro de limite (o
  Gemini manda o tempo de espera e qual cota estourou no corpo; outros, no
  header `Retry-After` ou em nada). Um tradutor genérico, pelo status HTTP
  e pelo `Retry-After`, atende provedor sem tradutor próprio, com menos
  precisão na espera. Dois provedores reais provam a troca: o Gemini e o
  Groq, pelo mesmo `ChatClient`, escolhidos pela variável.

## 5. Critérios de aceite

Automáticos (viram teste), com o embedding fake e um LLM fake roteirizado
que guarda o prompt recebido. Com o embedding fake, só texto idêntico fica
perto (score ~1); qualquer outro fica perto de 0, abaixo do limiar.

- **A1** Pergunta com o texto exato de um trecho da política de viagens →
  `200` com resposta; o prompt que chegou ao LLM tem as instruções, a
  pergunta e o trecho numerado; as fontes têm esse trecho, com título,
  páginas e score.
- **A2** Pergunta sem trecho acima do limiar → `200` sem resposta, fontes
  vazias, e o LLM não é chamado.
- **A3** Trecho de documento que não está `INDEXED` nunca entra no prompt.
- **A4** `question` vazia ou longa demais, `topK` fora da faixa → `400`.
- **A5** O LLM cita `[2]` e um número inexistente → as fontes têm só o
  trecho 2. O LLM diz que os trechos não respondem → sem resposta (RF6).
- **A6** Limites (RF7): `429` com espera curta e depois sucesso → `200`
  com duas chamadas; espera longa → `503` com `Retry-After`; cota do dia →
  `503`; provedor fora → `503`; resposta fora do formato → `502`.
- **A7** Sem provedor, a aplicação sobe com o LLM fake e avisa no log; o
  contexto não tem nenhum modelo de embedding do Spring AI (RNF3).
- **A8** Um teste de arquitetura falha o build se alguma classe fora de
  `infrastructure/ai` usar pacote de provedor (Google, OpenAI...) (RNF6).

Demo (roteiro manual, com chave), sobre as regras completas da fatia 2
(que contêm o recorte 702). No Gemini, cada pergunta que passa do limiar
gasta 1 das 20 requisições do dia: o roteiro fica em até ~10.

- **D1** Perguntas em português sobre as regras ("como funciona
  trample?", "o que acontece quando uma criatura com deathtouch causa
  dano?") → resposta correta, em português, citando as regras certas
  (`702.19`, `702.2`) com página. Pergunta em inglês → resposta em
  inglês. Rodada no Groq. O Gemini fica coberto pelos testes do
  `ChatClient` contra um servidor HTTP local (A6), sem rodada da D1: 20
  perguntas por dia, e em 04/12 só respondeu `503` e timeouts (plan §12).
- **D2** Calibragem do limiar: perguntas sem relação ("qual a receita de
  bolo de cenoura?") e perguntas do mesmo assunto que as regras não
  respondem → "não encontrei", sem chamada ao LLM (visível no log).
  Registrar os scores; ajustar o limiar se preciso.

## 6. Decisões propostas (o plan detalha)

1. **Spring AI com o `ChatClient`** pra falar com o LLM, pelos starters do
   Google GenAI e da OpenAI, configurados por propriedades (`spring.ai.*`). O
   `ChatClient` é a abstração portável do Spring AI, como o `KafkaTemplate`
   é a do Kafka: a regra de negócio fala com ele, e o provedor fica atrás
   do `ChatModel`. Por isso não há interface própria pro chat (a arquitetura
   previa um `ChatIntegration`), e o fake é um `ChatModel`. A tradução do
   erro de limite é a única peça por provedor (RNF6). Vira ADR 0009,
   substituindo em parte o ADR 0006 (interface própria por provedor) e o
   ADR 0001 (Spring AI na fatia 2).
2. **Embedding continua no adaptador próprio** (ADR 0007); a
   autoconfiguração de embedding do Spring AI é desligada (RNF3).
3. **Dois provedores no plano gratuito:** o Gemini Flash e o Groq (pela API
   compatível com a da OpenAI), modelos configuráveis. As condições dos
   planos gratuitos valem como no ADR 0007: corpus público na demo, plano
   pago num uso corporativo.
4. **Limiar absoluto** de 0,65, calibrado na D2.
5. **Saída estruturada** (texto + números das fontes) pelo `ChatClient`,
   em vez de procurar `[n]` no texto livre.
6. **`503` pro limite do provedor**, com uma única espera curta (RF7).
7. **Temperatura baixa** (~0,2): resposta presa aos trechos.
8. **Sem histórico de conversa:** cada pergunta é um pedido só.

## 7. Em aberto (o plan responde)

1. **Versão do Spring AI** compatível com o Spring Boot 4.1, publicada há
   pelo menos duas semanas, e o nome do starter do Google GenAI.
2. **Como o starter expõe o `429`** (que exceção, se traz o tempo de espera
   do `RetryInfo`) e se a cota do dia é distinguível da por minuto; e como
   o tradutor genérico (RNF6) lê o mesmo erro de outro provedor.
3. **Como escolher o provedor ativo** por propriedade quando há mais de um
   starter no classpath, e se vale deixar dois (o fake já prova a troca
   nos testes).
4. **Retry próprio do Spring AI:** alguns módulos repetem chamadas sozinhos
   (várias tentativas com espera crescente). Com 20 por dia, isso precisa
   ficar desligado ou limitado ao RF7.
5. **Corte relativo** além do absoluto (só trechos a até ~0,1 do melhor),
   se a D2 mostrar trechos fracos entrando junto com os bons.
6. **Tamanho do prompt:** 5 trechos de ~500 tokens + instruções ≈ 3 mil
   tokens por pergunta; cabe folgado nos 250 mil por minuto, mas conferir
   o custo em tokens na D1.
7. **Ferramenta do teste de arquitetura (A8):** ArchUnit ou um teste
   próprio que varre os imports.
