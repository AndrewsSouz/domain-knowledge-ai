# ADR 0009 — LLM pelo `ChatClient` do Spring AI, com o provedor trocável por configuração

- **Status:** aceito
- **Data:** 2026-12-04
- **Spec:** 003-consulta §6, item 1; RNF6
- **Substitui:** 0006, só no ponto do chat (a interface `ChatIntegration`);
  0001, só no ponto "Spring AI entra na fatia 2". O resto dos dois
  (fake-first, nenhum teste com provedor real, stack) continua valendo.

## Contexto

A fatia 3 gera a resposta com um LLM a partir dos trechos achados pela
busca. O provedor do roadmap é o Gemini Flash, que no plano gratuito
permite 20 requisições por dia. Num uso corporativo, o provedor é escolha
da empresa (contrato, região dos dados, custo) e muda com o tempo: trocar
de LLM tem que ser configuração, não reescrita.

O ADR 0006 previa uma interface nossa (`ChatIntegration`) com uma
implementação real e uma fake. O embedding seguiu esse caminho (ADR 0007).
Pro chat, a pergunta é se a interface nossa ainda acrescenta alguma coisa
ao que o Spring AI já oferece.

## Decisão

- A regra de negócio fala com o **`ChatClient` do Spring AI** (2.0.3). O
  provedor fica atrás do `ChatModel`, escolhido pela propriedade
  `spring.ai.model.chat` (variável `AI_CHAT_PROVIDER`). Sem provedor, um
  `ChatModel` fake (o mesmo fake-first do ADR 0006, em outra forma).
- **Sem interface nossa pro chat.** O `ChatClient` já é a abstração
  portável, como o `KafkaTemplate` é a do Kafka (`docs/sdd.md`).
- O que é de um provedor só fica em `infrastructure/ai`:
  - a **tradução do erro de limite**, num `ChatErrorTranslator` por
    provedor, com um tradutor genérico de reserva (status HTTP e
    `Retry-After`);
  - a **construção do cliente** quando o padrão do provedor não serve (no
    Google, pra desligar o retry do SDK e pôr timeout).
- A tradução e a **única repetição curta** ficam num **advisor** do
  `ChatClient` (o interceptor do Spring AI). A regra de negócio recebe o
  erro já traduzido.
- **Nenhum retry escondido:** o do SDK do Google (5 tentativas por
  padrão) e o do Spring AI (10) ficam desligados. Quem decide repetir é o
  advisor, uma vez, e só pra espera curta.
- Um **teste de arquitetura** (ArchUnit) falha o build se alguma classe
  fora de `infrastructure/ai` usar pacote de provedor.
- O **embedding continua no adaptador próprio** (ADR 0007), com a
  autoconfiguração de embedding do Spring AI desligada.

## Alternativas consideradas

- **Interface nossa (`ChatIntegration`) com implementação via Spring AI:**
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
- **Dois starters no build (Gemini e outro):** prova a troca, mas traz o
  SDK de um provedor que não é usado. O fake já é um segundo `ChatModel`
  nos testes.

## Consequências

- Trocar de LLM = trocar o starter, `AI_CHAT_PROVIDER` e as propriedades
  `spring.ai.<provedor>.*`. Um tradutor de erro próprio é opcional (sem
  ele, a espera do `429` é menos precisa).
- Trocar de **modelo de embedding** continua sendo migração de dados
  (reindexar), não configuração: backlog do roadmap.
- O projeto passa a depender do ciclo de versões do Spring AI, que anda
  junto com o do Spring Boot (2.0.x ↔ Boot 4.1).
- O fake conhece o formato da resposta estruturada; mudou o formato, muda
  o fake.
- O starter traz o SDK do Google e as dependências dele.
