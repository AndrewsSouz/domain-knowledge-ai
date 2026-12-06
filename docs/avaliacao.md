# Avaliação das respostas

Linha de base da qualidade das respostas (spec 007, bloco 3): o conjunto de
perguntas de `src/evaluation/resources/evaluation/questions.yaml` feito à
aplicação no ar, com os provedores de verdade e as Comprehensive Rules
completas indexadas. Como as medidas saem está no plan 007, §7.

Pra repetir: a aplicação no ar com o `.env` de verdade (`./gradlew bootRun`)
e as regras completas indexadas no grupo `todos`; depois,
`./gradlew evaluate`. O relatório sai em `build/evaluation/`.

## Execução de 05/12/2026

- LLM: `openai/gpt-oss-120b` no Groq; embedding: `gemini-embedding-2`
  (768 dimensões)
- Limiar de similaridade: 0,65; top-k: 5; janela do histórico: 10 mensagens
- 28 perguntas em 8 min 18 s, contando as esperas pelo limite por minuto do
  Groq; nenhuma pergunta terminou em erro

### Recuperação e resposta

Recall@5: um trecho da regra esperada entre os 5 da busca, sem o limiar.
MRR: média de 1/posição desse trecho. Falso negativo: "não encontrei" numa
pergunta que as regras respondem.

| Grupo | Perguntas | Recall@5 | MRR | Citou a regra | Falso negativo |
| --- | ---: | ---: | ---: | ---: | ---: |
| Respondíveis | 14 | 93% | 0,76 | 13 (93%) | 0 |
| · em português | 7 | 86% | 0,69 | 6 (86%) | 0 |
| · em inglês | 7 | 100% | 0,83 | 7 (100%) | 0 |
| Continuações | 6 | 100% | 0,70 | 5 (83%) | 0 |
| Total | 20 | 95% | 0,74 | 18 (90%) | 0 |

### Recusa

| Grupo | Perguntas | Recusou | Falso positivo |
| --- | ---: | ---: | ---: |
| Mesmo assunto, sem resposta | 4 | 4 (100%) | 0 |
| Sem relação | 4 | 4 (100%) | 0 |

### Tempo e tokens

Tempo da resposta sem as esperas do `503`; na continuação, só a dela.

| Grupo | p50 | p95 | Tokens por pergunta |
| --- | ---: | ---: | ---: |
| Respondíveis | 1,5 s | 5,2 s | 2.730 |
| Continuações | 3,9 s | 5,0 s | 3.751 |
| Mesmo assunto, sem resposta | 0,5 s | 5,0 s | 284 |
| Sem relação | 0,5 s | 0,5 s | 0 |

## Análise

**Nenhuma resposta inventada pra pergunta sem resposta, nenhum "não
encontrei" indevido.** As 8 perguntas sem resposta nas regras foram
recusadas, e as 20 respondíveis foram respondidas. As 4 sem relação nem
chegaram ao LLM (0 tokens, 0,5 s): nenhum trecho passou do limiar. Das do
mesmo assunto, a média de 284 tokens mostra que pelo menos uma passou do
limiar e foi recusada pelo LLM, que disse que os trechos não respondiam:
as duas barreiras da spec 003 (limiar antes, instrução no prompt depois)
funcionaram cada uma em uma parte dos casos.

**A continuação custa o dobro.** A reescrita é uma chamada a mais ao LLM:
p50 de 3,9 s contra 1,5 s da pergunta avulsa e ~3.750 tokens contra
~2.730. Em troca, as 6 continuações acharam a regra que a continuação pede
entre os 5 da busca (recall 100%).

**As duas perguntas que "erraram" mostram dois problemas diferentes.**

1. **`deathtouch` (português): gabarito incompleto, não erro da
   aplicação.** A pergunta "O que acontece com uma criatura que recebe dano
   de uma fonte com deathtouch?" esperava a 702.2. A busca trouxe o
   capítulo de dano (120) e o trecho das ações de estado com a 704.5h, e a
   resposta citou esse trecho. A 704.5h diz o mesmo que a 702.2b (a criatura
   é destruída como ação de estado). As Comprehensive Rules repetem a mesma
   regra em mais de um lugar, e o conjunto só aceitava um deles. O texto da
   resposta não foi guardado (a pergunta avulsa não fica no histórico),
   então a resposta em si não foi conferida. Em inglês, a continuação
   `deathtouch-then-trample` trouxe a 702.2c entre os 5. É a única
   respondível em que o idioma pode ter pesado (o recall em português é de
   86%, contra 100% em inglês), mas uma pergunta em 7 não basta pra
   concluir isso.

2. **`trample-then-first-strike`: a resposta afirma o contrário da fonte que
   cita.** A reescrita funcionou ("E se a criatura com trample também tiver
   first strike?"), a busca trouxe a 510.4 na posição 5, e a resposta citou
   a 702.19b e o trecho da 702.4b. A 702.4b diz, palavra por palavra, o
   mesmo que a 702.7b e a 510.4: na segunda etapa de dano, só dão dano as
   criaturas que não tinham first strike e as que têm double strike. A
   resposta termina com "Se a criatura ainda estiver em combate, ela
   novamente atribui dano seguindo as mesmas regras de trample na segunda
   etapa [4]", o que vale pra double strike, não pra first strike. A
   avaliação marcou erro porque a resposta não citou a 702.7 nem a 510.4, e
   não porque viu a frase errada: com a 702.4b no gabarito, esta resposta
   contaria como certa.

**O que a medida não pega.** O segundo caso é a limitação registrada na
spec 007 (decisão 7): a medida confere se a resposta cita um trecho da
regra certa, não se o que ela afirma bate com o trecho. Uma resposta que
cita a fonte certa e erra o detalhe conta como acerto. Achar esse tipo de
erro pede ler as respostas, ou um juiz (um segundo LLM que confere cada
afirmação contra as fontes citadas), que fica de fora por decisão da spec.

## Próximos passos

- Aceitar no gabarito as regras de mesmo texto (704.5h pra deathtouch,
  702.4b pra etapa de dano do first strike): sem isso, a medida pune a
  citação certa. Com isso, o caso do first strike passa a contar como
  acerto, e a limitação acima fica mais visível ainda.
- Guardar o texto da resposta no relatório das perguntas que erraram, pra
  análise não depender do histórico da conversa.
- Repetir a execução algumas vezes: o LLM não é determinístico, e uma
  pergunta vale 7 pontos percentuais nas 14 respondíveis e 14 nas 7 de
  cada idioma.
