---
id: "007"
slug: acabamento
titulo: "Fatia 7 — Acabamento"
versao: "0.7.1"
status: congelada
criada_em: 2026-12-05
revisada_em: 2026-12-06
implementacao: "1.0.0"
---

> Escopo da fatia 7 do `docs/roadmap.md`. Alterações de escopo sobem a versão
> deste arquivo e entram no `CHANGELOG.md`. Arquitetura em
> `docs/arquitetura.md`; decisões em `docs/adr/`.

# Fatia 7 — Acabamento

## 1. Objetivo

As fatias 1 a 6 entregaram o produto: upload, indexação, pergunta com
fontes, permissão, conversa e resiliência. Falta o que separa um sistema
que funciona de um que dá pra operar e defender:

1. **Revisão:** o código foi escrito em seis fatias, e as regras de
   escrita só ficaram explícitas no fim (`docs/boas-praticas.md`). Uma
   revisão de todo o código por essas regras acerta o que ficou pra trás.
2. **Observabilidade:** hoje só existe o log. Não dá pra responder
   "quantos documentos falharam esta semana?", "quanto da indexação é
   espera pelo provedor?" ou "onde foram os 4 segundos desta pergunta?".
3. **Avaliação:** a qualidade das respostas foi conferida no olho, em
   meia dúzia de perguntas por fatia. Sem um número, não dá pra saber se
   uma mudança (limiar, top-k, prompt, modelo) melhorou ou piorou.
4. **Segurança e qualidade contínuas:** nada confere sozinho, a cada
   mudança, se o build passa, se alguma dependência tem vulnerabilidade
   conhecida ou se a qualidade do código caiu.

A fatia é entregue em quatro blocos, nessa ordem, e cada bloco entregue é
uma versão: **0.7.0** (revisão), **0.8.0** (observabilidade), **0.9.0**
(avaliação) e **1.0.0** (segurança, qualidade e README final).

Termos usados daqui pra frente:

- **Métrica:** um número medido ao longo do tempo (contador, valor atual
  ou distribuição de durações), com etiquetas (*tags*) que separam os
  casos, como o status do documento.
- **Cardinalidade:** quantos valores diferentes uma etiqueta pode ter. Id
  de pessoa ou de documento numa etiqueta cria uma série por valor e
  derruba o banco de métricas.
- **Trace:** o caminho de uma operação pelo sistema, mesmo atravessando
  threads e o Kafka. É feito de **spans**, um por etapa (requisição HTTP,
  publicação, consumo, chamada ao provedor), cada um com início e duração.
- **p95:** o valor abaixo do qual ficam 95% das medidas; mostra a demora
  que alguém de fato sente, que a média esconde.
- **Conjunto de avaliação:** perguntas com a resposta conhecida (as regras
  que respondem cada uma), usadas pra medir o sistema sempre do mesmo
  jeito.
- **recall@k:** em quantas das perguntas a regra esperada aparece entre os
  `k` trechos recuperados. Se não aparece, o LLM não tem como acertar.
- **MRR** (*mean reciprocal rank*): média de `1/posição` do primeiro
  trecho certo (1º lugar vale 1; 2º, 0,5; ausente, 0). Mede se o trecho
  certo vem no alto da lista.
- **CVE / CVSS:** o identificador público de uma vulnerabilidade conhecida
  e a nota de gravidade dela, de 0 a 10 (7 ou mais é alta).
- **Quality gate:** as condições mínimas (cobertura, bugs, problemas de
  segurança no código novo) que a análise do Sonar exige pra aprovar.

## 2. Fora do escopo

Logs centralizados (Loki, Elasticsearch) e alertas; LLM como juiz da
resposta; teste de carga; teste de segurança com a aplicação rodando
(DAST, como o OWASP ZAP); atualização automática de dependências
(Dependabot); deploy em nuvem. Mudar parâmetros do RAG (limiar, top-k,
prompt) por causa da avaliação também fica de fora: a avaliação desta
fatia é a linha de base, e cada mudança futura se mede contra ela.

## 3. Requisitos funcionais

### Bloco 1 — Revisão (0.7.0)

**RF1 — Revisão de todo o código.** Todo o código de produção e de teste
é revisado pelas regras do `docs/boas-praticas.md`. Cada achado registra
o arquivo, a seção da página que ele fere, a severidade (bug, risco,
clareza, gosto; §13 da página) e a correção proposta. Os achados ficam em
`specs/007-acabamento/revisao.md`, agrupados por domínio.

**RF2 — O que vira correção.** Bug e risco são corrigidos; um bug
corrigido ganha um teste que falha sem a correção. Clareza é decidida
achado a achado, e a decisão fica registrada ao lado dele. Gosto só fica
anotado.

**RF3 — Comportamento preservado.** Fora os bugs corrigidos, a revisão não
muda o que a aplicação faz: API, eventos, schema e mensagens continuam
iguais.

**RF4 — Regras no build.** As regras da página que dá pra conferir pela
estrutura do código viram regra do `ArchitectureTest` (por exemplo:
`@Autowired` só em teste, classe de `util` `final` com construtor privado,
`@Transactional` fora de controller).

### Bloco 2 — Observabilidade (0.8.0)

**RF5 — Métricas.** A aplicação expõe métricas no formato do Prometheus
(`/actuator/prometheus`) que respondem:

- quantos documentos há em cada status, e quantos foram pra `FAILED`;
- quanto tempo leva a indexação de um documento (p50 e p95) e quanto dela
  é espera pelo limite do provedor de embedding;
- quantos eventos estão pendentes no outbox e há quanto tempo o mais
  velho espera;
- quantas mensagens o consumidor ainda não leu (atraso do consumidor,
  *consumer lag*);
- quantas perguntas por minuto, quantas sem resposta (separando "nenhum
  trecho passou do limiar" de "o LLM disse que os trechos não
  respondem") e a duração de cada etapa (reescrita, embedding, busca,
  LLM);
- quantos tokens o LLM gasta por pergunta e quantas vezes o provedor
  recusou por limite ou indisponibilidade (`503`);
- as métricas padrão de HTTP, JVM, pool de conexões e Kafka.

**RF6 — Trace do documento.** O upload abre um trace que segue até o fim
da indexação: requisição, gravação no outbox, publicação, consumo,
extração, cada lote de embeddings e gravação dos trechos. O trace
atravessa o outbox: o evento publicado minutos depois (Kafka fora no
upload, spec 006) continua no trace do upload.

**RF7 — Trace da pergunta.** A pergunta, avulsa ou numa conversa, tem um
trace com um span por etapa: leitura do histórico, reescrita, embedding,
busca e LLM.

**RF8 — Trace no log.** A linha de log de uma requisição ou do fluxo de
um documento leva o id do trace, ao lado do contexto que já existe
(`[userId]`, `[conversationId]`, `[documentId]`), pra ir do log ao trace.

**RF9 — Painel.** Um perfil opcional do `docker compose`
(`observability`) sobe Prometheus, Grafana e Jaeger já configurados: o
Grafana abre com um painel pronto com as métricas do RF5, e o Jaeger
mostra os traces do RF6 e do RF7. Sem o perfil, o compose continua como
hoje.

### Bloco 3 — Avaliação (0.9.0)

**RF10 — Conjunto de avaliação.** Um arquivo versionado com perguntas
sobre as Comprehensive Rules, cada uma com uma categoria:

- **respondível:** com as regras que respondem (ex.: `702.19`), em
  português e em inglês;
- **mesmo assunto, sem resposta nas regras** (ex.: a carta mais cara):
  o certo é não responder;
- **sem relação** (ex.: receita de bolo): o certo é não responder;
- **continuação de conversa:** uma pergunta inicial e uma de continuação
  ("e se ela também tiver first strike?"), com as regras que respondem a
  continuação.

**RF11 — Medidas.** A avaliação faz cada pergunta à aplicação rodando
(com os provedores de verdade e as regras completas indexadas) e mede:

- **recuperação:** recall@5 e MRR nas respondíveis e nas continuações;
  um trecho conta como da regra esperada quando contém o número dela;
- **resposta:** nas respondíveis, quantas citam pelo menos um trecho da
  regra esperada e quantas respondem "não encontrei" (falso negativo);
- **recusa:** nas sem resposta e sem relação, quantas respondem "não
  encontrei" e quantas inventam uma resposta (falso positivo);
- tempo de resposta (p50 e p95) e tokens por pergunta.

**RF12 — Relatório.** Cada execução gera um relatório com a data, a
configuração (modelos, limiar, top-k, janela do histórico) e os números
do RF11, mais a lista das perguntas que erraram e o que voltou nelas. A
primeira execução, analisada, fica em `docs/avaliacao.md` como linha de
base.

**RF13 — Fora do build.** A avaliação roda por um comando próprio
(`./gradlew evaluate`), nunca no `./gradlew build`: ela chama provedor
pago e depende do corpus indexado. Respeita o limite do provedor: um
`503` com `Retry-After` espera e repete a pergunta.

### Bloco 4 — Segurança, qualidade e 1.0.0

**RF14 — CI.** Um workflow do GitHub Actions roda o build com todos os
testes a cada push na `main` e a cada pull request (o push em outra
branch roda pelo pull request dela).

**RF15 — Dependências vulneráveis.** O OWASP Dependency-Check confere as
dependências contra as vulnerabilidades conhecidas (base do NVD) no CI. O
workflow falha com uma vulnerabilidade de CVSS 7 ou mais; um falso
positivo só passa com supressão justificada num arquivo versionado. As
vulnerabilidades altas encontradas na primeira execução são corrigidas
(atualizando a dependência) ou suprimidas com justificativa.

**RF16 — Qualidade.** O SonarCloud analisa o código a cada push na `main`
e a cada pull request, com a cobertura dos testes. Os achados da primeira análise são classificados
como na revisão (RF2), e o quality gate passa.

**RF17 — README final.** O README apresenta o projeto pra quem chega:
o problema, a arquitetura num diagrama, como rodar, a demo, as decisões
(com link pros ADRs), os números (avaliação e métricas), as limitações
conhecidas e os badges do CI, do Dependency-Check e do Sonar.

**RF18 — 1.0.0.** Todas as specs `congelada`, roadmap e CHANGELOG
coerentes, `VERSION` 1.0.0 e a tag `v1.0.0`.

## 4. Requisitos não funcionais

- **RNF1** Nenhuma métrica, span ou log leva o texto da pergunta, da
  resposta, da reescrita ou do documento, nem segredo (`docs/boas-praticas.md`
  §11). Nenhuma etiqueta de métrica leva id de pessoa, documento ou
  conversa (cardinalidade); no trace, o id do documento pode ir como
  atributo do span.
- **RNF2** O perfil `observability` cabe na máquina de desenvolvimento
  (7,6 GB): a memória dele é medida na demo e registrada, com meta de até
  ~300 MB a mais que o compose de hoje.
- **RNF3** Sem o perfil, a aplicação sobe e funciona como hoje: sem
  coletor de traces, os spans são descartados sem erro e sem atraso.
- **RNF4** O `./gradlew build` continua sem chave nenhuma, sem internet
  além das dependências e sem chamar provedor pago (ADR 0006). Avaliação,
  Dependency-Check e Sonar rodam fora dele.
- **RNF5** Segredos do CI (chave do NVD, token do Sonar) ficam nos
  secrets do repositório, nunca no código.
- **RNF6** Instrumentação não muda o comportamento: os testes que já
  existem passam sem alteração.

## 5. Critérios de aceite

Automáticos (viram teste ou verificação no CI):

- **A1** (bloco 1) Build verde depois das correções; cada bug corrigido
  tem um teste que falha sem a correção.
- **A2** (bloco 1) As regras novas do `ArchitectureTest` (RF4) passam.
- **A3** (bloco 2) Depois de um upload indexado e de uma pergunta, o
  `/actuator/prometheus` tem as métricas do RF5 com os valores esperados
  (documentos por status, duração da indexação, pendentes no outbox,
  perguntas com e sem resposta).
- **A4** (bloco 2) Nenhuma etiqueta das métricas da aplicação tem id de
  pessoa, documento ou conversa, nem texto da pergunta (RNF1).
- **A5** (bloco 2) O mesmo id de trace aparece na requisição do upload,
  na publicação pelo outbox e na indexação, inclusive quando o evento é
  publicado depois de o Kafka voltar (RF6).
- **A6** (bloco 2) A pergunta numa conversa gera um trace com os spans de
  histórico, reescrita, embedding, busca e LLM (RF7).
- **A7** (bloco 2) A linha de log de uma requisição leva o id do trace
  (RF8).
- **A8** (bloco 3) O cálculo das medidas (recall@5, MRR, citação certa,
  falso negativo e falso positivo) é testado com respostas fixas.
- **A9** (bloco 3) O conjunto de avaliação é válido: toda pergunta tem
  categoria, toda respondível e toda continuação têm pelo menos uma regra
  esperada.
- **A10** (bloco 4) O workflow do CI roda verde no GitHub Actions.
- **A11** (bloco 4) Dependency-Check sem vulnerabilidade de CVSS 7 ou
  mais fora das supressões justificadas.
- **A12** (bloco 4) Quality gate do SonarCloud passando.

Demo (roteiro manual):

- **D1** (bloco 2) Com o perfil `observability`: upload do recorte 702 e
  três perguntas (uma respondida, uma abaixo do limiar, uma numa
  conversa). O painel do Grafana mostra os números; o Jaeger mostra o
  trace do upload até o `INDEXED` e o da pergunta com as etapas. Memória
  do perfil medida (RNF2).
- **D2** (bloco 3) Avaliação rodada nas regras completas com os
  provedores de verdade; relatório analisado em `docs/avaliacao.md`.
- **D3** (bloco 4) README seguido do zero num clone limpo: compose,
  `bootRun`, demo.

## 6. Decisões propostas (o plan detalha)

1. **Uma versão por bloco** (0.7.0 a 1.0.0): cada bloco entregue pode ser
   publicado sozinho, e a revisão (que mexe em tudo) não fica misturada
   com código novo.
2. **Revisão antes de tudo:** o código novo dos blocos seguintes já nasce
   sobre a base revisada.
3. **Micrometer e OpenTelemetry:** métricas pelo Micrometer (o padrão do
   Spring Boot) e traces pelo Micrometer Tracing com o OpenTelemetry,
   exportados no protocolo OTLP. Trocar o Jaeger por outro coletor é só
   configuração.
4. **O trace atravessa o outbox guardando o contexto no evento:** o
   cabeçalho W3C `traceparent` do upload é gravado junto com o evento e
   vai como cabeçalho da mensagem quando o publicador a envia (vira ADR).
   Sem isso, o trace do upload morre na transação e a indexação começa um
   trace solto.
5. **Painel e coletor num perfil opcional do compose**, não no padrão: o
   dia a dia não paga a memória deles (RNF2).
6. **Avaliação pela API, contra a aplicação rodando**, e não por dentro
   do código: mede o que quem usa recebe (permissão, limiar, reescrita,
   formato), com o mesmo caminho da demo.
7. **Sem LLM como juiz:** as medidas são determinísticas (número de regra
   no trecho, citação, "não encontrei"). Não pegam a resposta que cita a
   regra certa e inventa um detalhe; isso fica registrado como limitação
   no relatório.
8. **GitHub Actions com Dependency-Check e SonarCloud:** grátis pra
   repositório público, e o resultado aparece pra quem visita o
   repositório (badges). O Dependency-Check é o da OWASP, com a base do
   NVD, que pede uma chave grátis.
9. **Correção de segurança respeita a regra das duas semanas:** se a
   versão que corrige uma vulnerabilidade foi publicada há menos de duas
   semanas, a vulnerabilidade fica suprimida, com a justificativa e a data
   em que a versão completa as duas semanas; nessa data, a dependência é
   atualizada e a supressão sai.
10. **Quality gate com o padrão do Sonar:** 80% de cobertura no código
    novo.

## 7. Em aberto (o plan responde)

1. **Formato de `revisao.md`:** tabela por domínio ou lista com id
   (`R01`...), e onde fica a decisão de cada achado de clareza.
2. **Quais regras do `docs/boas-praticas.md` viram regra do
   `ArchitectureTest`** (RF4).
3. **Nomes e etiquetas das métricas;** como medir "documentos por status"
   (consulta periódica ao banco ou contadores nas transições) e o que já
   vem pronto do Spring AI (tokens, duração da chamada ao LLM).
4. **Onde fica o `/actuator/prometheus`:** porta própria de gerenciamento
   (que o gateway não expõe) ou a mesma porta, e se pede o `X-User-Id`.
5. **Spans do banco:** JDBC e MongoDB entram no trace ou só as etapas do
   domínio.
6. **Imagens e versões** do Prometheus, Grafana e Jaeger; o painel
   versionado como JSON.
7. **Formato do conjunto de avaliação** (YAML ou JSON), quantas perguntas
   por categoria e onde o código da avaliação mora (source set próprio,
   pra não entrar no jar da aplicação).
