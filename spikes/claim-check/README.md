# Testando o Spring AI Agent

O [Spring AI Agent](https://spring.io/blog/2026/12/03/spring-ai-agent-announcement)
é uma biblioteca nova e ainda experimental do Spring pra criar agentes de IA
em Java. Este é um teste da versão 0.8.0, separado da aplicação.

## A ideia

O agente é desenhado como um **grafo**, um fluxograma em código:

- **Nó:** um passo. Pode ser uma chamada ao LLM ou código Java comum.
- **Aresta:** a ligação entre dois passos. Pode ter uma condição, como "se
  achou problema, volta".

O LLM faz a parte dele dentro de um passo, e o código decide pra onde ir
depois.

## O exemplo

Um agente que escreve uma resposta e a confere antes de entregar:

```mermaid
flowchart LR
    escreve["Escreve<br/>(LLM)"] --> fontes["Confere as fontes<br/>(código)"]
    fontes --> julga["Julga a resposta<br/>(LLM)"]
    julga --> pronta([Pronta])
    fontes -.->|problema| escreve
    julga -.->|problema| escreve
```

Em código, simplificado:

```java
g.edge(g.start, write);
g.edge(write, checkSources);
g.conditionalEdge(checkSources, write, hasProblems); // achou problema: volta
g.edge(checkSources, judge);
g.conditionalEdge(judge, write, hasProblems);
g.edge(judge, g.end);
```

Depois de três tentativas sem passar, a resposta é recusada. O grafo
completo está em
[`ClaimCheckAgent`](src/main/java/com/domainknowledge/spike/claimcheck/ClaimCheckAgent.java).

## O que deu pra ver

- **O fluxo fica fácil de ler**, porque está todo num lugar só.
- **Dá pra testar sem LLM:** um modelo fake devolve respostas prontas, e o
  teste confere o caminho que o grafo seguiu.
- **Cada agente pode ter a própria conversa:** quem julga não vê a conversa
  de quem escreveu.
- **Conferir custa caro:** de 5 a 13 mil tokens por pergunta, contra cerca
  de 2.700 da aplicação.
- **Ainda é cedo pra usar na aplicação:** a biblioteca é experimental e pede
  uma versão do Spring AI mais nova que a do projeto.

No teste com o LLM de verdade, o agente barrou as 4 respostas erradas nas 4
rodadas e recusou por engano 1 das 16 vezes em que a resposta estava certa.
A amostra é pequena: mostra que a ideia funciona, não o quanto ela acerta.

## Rodar

Os testes, sem LLM:

```bash
./gradlew -p spikes/claim-check test
```

Com o LLM de verdade, a aplicação precisa estar no ar, com as chaves e os
documentos da demo ([configuração](../../docs/configuracao.md)):

```bash
./gradlew -q -p spikes/claim-check run --args="flow"
```
