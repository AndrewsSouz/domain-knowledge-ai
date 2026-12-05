# ADR 0012 — Histórico de conversa no MongoDB

- **Status:** aceito
- **Data:** 2026-12-05
- **Spec:** 005-conversa §6, itens 1 e 6; RNF1 e RNF2

## Contexto

A partir da 0.5.0, a pessoa conversa: pergunta, recebe a resposta e
pergunta de novo em cima dela. Cada conversa guarda as perguntas e as
respostas, e cada resposta leva as fontes citadas (documento, trecho,
páginas, score e texto). As últimas mensagens voltam pro LLM a cada
pergunta nova, e a conversa parada por um tempo deve sumir sozinha.

O que se faz com esse dado é sempre a conversa inteira de uma pessoa: criar,
acrescentar um par pergunta e resposta, ler as últimas mensagens, ler
tudo, listar as conversas dela. Não há consulta que cruze conversas com
documentos, nem transação que precise envolver os dois.

## Decisão

- O histórico fica no **MongoDB** (8.0), num banco separado do Postgres.
  Documentos e trechos continuam no Postgres.
- **Uma conversa é um documento** do MongoDB, com o dono, as datas e a
  lista de mensagens dentro. Cada mensagem guarda o que a aplicação precisa
  depois: o texto, a pergunta reescrita (na pergunta), se respondeu e as
  fontes (na resposta).
- A **expiração** é um índice TTL na data da última pergunta: o próprio
  MongoDB apaga a conversa parada há mais que o prazo.
- A **memória de conversa é própria** (Spring Data MongoDB), e não a do
  Spring AI: a memória pronta guarda o texto das mensagens, e a conversa
  aqui guarda também o dono, as fontes e a pergunta reescrita. A janela das
  últimas N mensagens é uma consulta própria.

## Alternativas consideradas

- **Postgres, que já está no projeto:** duas tabelas (conversa e
  mensagem), ou uma com as mensagens numa coluna `jsonb`, e a expiração
  num `delete` agendado. Funciona, e é menos uma peça pra subir, testar e
  operar. Perde pros motivos abaixo: o formato do dado é um documento
  aninhado, a expiração viria por código próprio, e o histórico, que cresce
  bem mais rápido que os documentos, dividiria o banco, o backup e a escala
  com a base de conhecimento.
- **Redis:** TTL nativo e rápido, mas a conversa é dado da pessoa, que ela
  volta pra ler; guardar só em memória (ou depender da persistência do
  Redis) não combina.
- **Memória de conversa do Spring AI** (`ChatMemory` com um repositório
  pronto): menos código, mas guarda só o papel e o texto de cada mensagem.

## Consequências

- Mais um serviço no `docker compose` (com o cache limitado; a máquina de
  desenvolvimento tem 7,6 GB) e mais um container nos testes de integração.
- O documento do MongoDB tem limite de 16 MB: uma conversa chega lá depois
  de centenas de pares pergunta e resposta. Com a expiração, não é um caso
  real nesta fatia; se virar, as mensagens vão pra uma coleção própria.
- O TTL não apaga na hora: o MongoDB passa pelos índices de expiração uma
  vez por minuto.
- Conversa e documentos não têm transação entre si. Não precisam: a
  conversa guarda uma cópia das fontes que mostrou, e não uma referência
  que precisasse continuar válida.
