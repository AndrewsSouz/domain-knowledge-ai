# ADR 0007 — Embeddings com o Gemini Embedding 2, chamado direto pela API

- **Status:** aceito
- **Data:** 2026-11-30
- **Spec:** 002-indexacao §7, itens 1 e 3
- **Substitui:** 0006 e 0001, só no ponto "Spring AI" (implementação real
  do embedding pelo Spring AI, que entraria na fatia 2); o resto dos dois
  (interface, fake, nenhum teste com provedor real, stack) continua
  valendo.

## Contexto

A fatia 2 gera um embedding por trecho e um por pergunta. O provedor já
estava escolhido no roadmap (Gemini); falta o modelo, a dimensão do vetor e
como a aplicação fala com ele.

O plano gratuito limita o modelo de embedding a 100 requisições e 30 mil
tokens por minuto e 1.000 requisições por dia (medido em 23/11/2026). As
regras completas do corpus de demonstração têm ~250 mil tokens (medido com
o contador do próprio modelo): indexar leva vários minutos, e a aplicação precisa distinguir "espere um minuto"
de "a cota do dia acabou", que pedem reações opostas.

## Decisão

- Modelo **`gemini-embedding-2`** (estável desde abril de 2026, até 8.192
  tokens por texto), com vetor de **768 dimensões**
  (`outputDimensionality`).
- Trecho e pergunta marcados por prefixo no texto, que é como esse modelo
  recebe a tarefa (ele não aceita `taskType`).
- Chamada **direta à API REST** (`batchEmbedContents`) com o `RestClient`
  do Spring, atrás da `EmbeddingIntegration` (ADR 0006), sem SDK do Google
  e sem Spring AI.
- Plano gratuito só no desenvolvimento e na demo.

## Alternativas consideradas

- **`gemini-embedding-001`:** só texto, até 2.048 tokens por texto, e o
  vetor reduzido precisa ser normalizado à mão. Fica como plano B: troca
  por configuração, com reindexação.
- **3.072 ou 1.536 dimensões:** 3.072 passa do limite de 2.000 dimensões
  do índice HNSW do pgvector; 1.536 ocupa o dobro de 768. Pela tabela da
  própria documentação a perda de qualidade de 768 é mínima (67,99 contra
  68,17 no MTEB).
- **Spring AI (módulo de embedding do Google):** menos código pra chamada
  feliz, mas esconde o que esta fatia precisa controlar: lote do tamanho
  certo, um `content` por trecho, o prefixo de tarefa, e o corpo do `429`
  (qual cota estourou e quanto esperar). Também traz retry automático
  próprio, que brigaria com o limitador da aplicação. A fatia 3 avalia o
  Spring AI pro LLM, onde a troca de provedor pesa mais.
- **SDK do Google (`google-genai`):** mais uma dependência pra uma chamada
  HTTP só, e os erros chegam como exceção genérica do SDK.
- **Modelo local (Ollama):** sem cota, mas sem RAM sobrando na máquina de
  desenvolvimento ao lado de Kafka, Postgres e storage.

## Consequências

- A aplicação controla lote, espera e erro, e o `429` vira comportamento
  testado (cota por minuto espera e repete; cota do dia vira `FAILED` com
  mensagem clara).
- O código do adaptador é do projeto: mudança na API do Gemini pede mudança aqui.
- Vetores de modelos diferentes não se comparam: cada trecho grava o modelo
  que o gerou, a busca filtra por ele, e trocar de modelo exige reindexar.
- No plano gratuito, o Google pode usar o conteúdo enviado pra melhorar os
  produtos dele. O corpus da demo é público, então não pesa; num uso
  corporativo, o plano pago (onde isso não acontece) é obrigatório.
