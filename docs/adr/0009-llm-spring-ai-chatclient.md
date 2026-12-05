# ADR 0009 — LLM pelo `ChatClient` do Spring AI, com o provedor trocável por configuração

- **Status:** aceito
- **Data:** 2026-12-04
- **Spec:** 003-consulta §6, itens 1 e 3; RNF6
- **Substitui:** 0006, só no ponto do chat (a interface `ChatIntegration`);
  0001, só no ponto "Spring AI entra na fatia 2". O resto dos dois
  (fake-first, nenhum teste com provedor real, stack) continua valendo.

## Contexto

A fatia 3 gera a resposta com um LLM a partir dos trechos achados pela
busca. Num uso corporativo, o provedor é escolha da empresa (contrato,
região dos dados, custo) e muda com o tempo: trocar de LLM tem que ser
configuração, não reescrita. Os planos gratuitos são apertados e
instáveis: o Gemini Flash dá 20 requisições por dia e, em pico de uso,
passou de 30 s pra responder um prompt de 7 tokens.

O ADR 0006 previa uma interface própria (`ChatIntegration`) com uma
implementação real e uma fake. O embedding seguiu esse caminho (ADR 0007).
Pro chat, a pergunta é se uma interface própria ainda acrescenta alguma coisa
ao que o Spring AI já oferece.

## Decisão

- A regra de negócio fala com o **`ChatClient` do Spring AI** (2.0.3). O
  provedor fica atrás do `ChatModel`, escolhido pela propriedade
  `spring.ai.model.chat` (variável `AI_CHAT_PROVIDER`). Sem provedor, um
  `ChatModel` fake (o mesmo fake-first do ADR 0006, em outra forma).
- **Dois provedores reais no build**, pra que a troca seja prova e não
  promessa:
  - **Gemini Flash** (`google-genai`), pelo starter do Google GenAI;
  - **Groq** (`openai`), pelo starter da OpenAI apontado pra API
    compatível do Groq (`spring.ai.openai.base-url`), com o
    `gpt-oss-120b`. O mesmo starter atende a OpenAI, o Azure OpenAI ou
    qualquer API compatível, só mudando as propriedades.
- **Sem interface própria pro chat.** O `ChatClient` já é a abstração
  portável, como o `KafkaTemplate` é a do Kafka (`docs/sdd.md`).
- O que é de um provedor só fica em `infrastructure/ai`:
  - a **tradução do erro de limite**, num `ChatErrorTranslator` por SDK
    (Google e OpenAI), com um tradutor genérico de reserva (status HTTP e
    `Retry-After`);
  - o que o starter não resolve por propriedade: no Google, o `Client`
    próprio, pra desligar o retry do SDK e pôr timeout; nos dois, a
    checagem de que a chave existe (o SDK da OpenAI sobe calado sem ela).
- A tradução e a **única repetição curta** ficam num **advisor** do
  `ChatClient` (o interceptor do Spring AI). A regra de negócio recebe o
  erro já traduzido.
- **Nenhum retry escondido:** o do SDK do Google (5 tentativas por
  padrão), o do SDK da OpenAI (3, no padrão do Spring AI) e o do
  `RetryTemplate` do Spring AI ficam desligados. Quem decide repetir é o
  advisor, uma vez, e só pra espera curta.
- Um **teste de arquitetura** (ArchUnit) falha o build se alguma classe
  fora de `infrastructure/ai` usar pacote de provedor.
- O **embedding continua no adaptador próprio** (ADR 0007), com a
  autoconfiguração de embedding (e de imagem, áudio e moderação) do Spring
  AI desligada.

## Alternativas consideradas

- **Interface própria (`ChatIntegration`) com implementação via Spring AI:**
  uma camada a mais pra traduzir prompt e resposta entre dois modelos
  quase iguais, e o projeto deixaria de mostrar o uso idiomático do
  `ChatClient` (advisors, saída estruturada). A portabilidade já vem do
  Spring AI; o que não vem (erro de limite) está isolado nos tradutores.
- **Chamada direta à API REST, como no embedding:** controle total, mas
  cada provedor novo seria um adaptador novo (prompt, saída estruturada,
  erro). No embedding isso compensou porque a fatia precisava controlar
  lote, prefixo e cota; no chat é uma chamada por pergunta.
- **SDK do Google direto:** prende a regra de negócio ao Google.
- **Escolher o provedor pela presença da chave (como no embedding):** a
  regra "tem chave do Google → Google" ficaria no código e quebraria a
  troca. Uma variável explícita custa uma linha no `.env`.
- **OpenRouter como segundo provedor:** também é compatível com a API da
  OpenAI, mas os modelos gratuitos dão 50 requisições por dia, falha conta
  na cota, e o provedor por trás do modelo varia (latência e suporte à
  saída estruturada junto). O Groq responde rápido, dá 1.000 por dia e
  garante o schema (`strict`) no `gpt-oss-120b`.
- **Um starter só, com o fake como segundo `ChatModel`:** menos
  dependência, mas a troca ficaria provada só contra um dublê.

## Consequências

- Trocar de LLM = `AI_CHAT_PROVIDER` e as propriedades
  `spring.ai.<provedor>.*`; provedor de outra família, mais o starter. Um
  tradutor de erro próprio é opcional (sem ele, a espera do `429` é menos
  precisa).
- Trocar de **modelo de embedding** continua sendo migração de dados
  (reindexar), não configuração: backlog do roadmap.
- O projeto passa a depender do ciclo de versões do Spring AI, que anda
  junto com o do Spring Boot (2.0.x ↔ Boot 4.1).
- Os dois starters trazem os SDKs do Google e da OpenAI e as dependências
  deles, mesmo com um provedor só ativo.
- O fake conhece o formato da resposta estruturada; mudou o formato, muda
  o fake.
