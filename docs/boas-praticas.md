# Boas práticas de código

Como o código deste projeto é escrito e revisado. Os princípios são os
conhecidos (responsabilidade única, SOLID, KISS, YAGNI, DRY, clean code);
o que esta página acrescenta é **como eles se aplicam aqui** e **quem
ganha quando dois brigam**. Cada regra tem um exemplo do próprio código.

As regras de organização (pacotes por papel, builder, Lombok, código em
inglês) estão no [`docs/sdd.md`](sdd.md); o `ArchitectureTest` (e o
`TestCodeArchitectureTest`, pros testes) confere as que dá pra conferir no
build.

## 1. Quando as regras brigam

Na dúvida, nesta ordem:

1. **Correto e testado.** Nenhuma regra de estilo justifica um caso sem
   teste.
2. **Fácil de ler** pra quem chega sem contexto.
3. **Simples** (KISS, YAGNI): a solução com menos peças que resolve o
   problema de hoje.
4. **Sem repetição** (DRY), quando juntar não piora o 2 e o 3.
5. **Fácil de estender**, só onde a extensão já está prevista (ADR,
   roadmap).

Por isso uma repetição pequena e óbvia pode ficar, se a abstração que a
removeria for mais difícil de entender (§4); e uma interface não nasce "pra
poder trocar depois" (§3).

## 2. Responsabilidade

- **Uma classe, um motivo pra mudar.** Quem orquestra chama, não calcula: o
  `DocumentUploadService` decide a ordem (grupos, tipo, hash, duplicado,
  storage, registro), e cada passo é de outra classe
  (`ContentTypeDetector`, `ContentHasher`, `DocumentEnqueuer`).
- **Um método, uma coisa, e o nome diz qual.** Um "e" no nome
  (`storeRegisterAndEnqueue`) é aceitável quando o método é justamente a
  sequência; se cada parte tiver regra própria, vira método.
- **Transação do tamanho do que precisa ser atômico**, numa classe que só
  faz isso quando o resto do fluxo não cabe nela (`DocumentEnqueuer`:
  documento e evento; o storage fica fora).
- **Sinais pra olhar de novo** (não são leis): método com mais de ~30
  linhas, classe com mais de ~300, mais de ~5 dependências injetadas, mais
  de ~4 parâmetros (aí vira um `record` com builder), parâmetro booleano
  que muda o comportamento, aninhamento com mais de 3 níveis.

## 3. Interfaces e abstração

Interface nasce em três casos, e só neles:

| Caso | Exemplo |
| --- | --- |
| Fronteira com um sistema externo que pode ser trocado | `ObjectStorage`, `EmbeddingIntegration` (com o fake) |
| Costura pra teste de algo que o teste não controla | `Clock`, `Sleeper` |
| Conjunto fechado de casos | `UploadResult` (`sealed`, o `switch` não compila se aparecer um terceiro) |

- **Fora desses casos, não se cria interface.** Uma interface com uma
  implementação só, criada pra uma troca que ninguém previu, é uma camada a
  mais pra ler e manter sem ganho. Se a troca for decidida um dia, extrair
  a interface da classe que já existe é um refactor pequeno.
- Pelo mesmo motivo o Kafka não tem interface própria: o `KafkaTemplate` já
  é a abstração, e não há troca de broker prevista. O LLM fica atrás do
  `ChatClient` do Spring AI, que já é a abstração portável (ADR 0009).
- **Quem implementa cumpre o contrato inteiro** (Liskov): o
  `FakeEmbeddingIntegration` devolve vetores na mesma dimensão do real, e
  o código não precisa saber qual dos dois está rodando.
- **A dependência aponta pra dentro:** o domínio não conhece SDK de
  fornecedor, Spring Security nem MongoDB; a infraestrutura não conhece o
  domínio. Quando ela precisa avisar o domínio, publica um evento
  (`OutboxEventPublished` → `DocumentQueuedListener`).

## 4. Repetição

- **Conhecimento repetido não pode, nem na segunda vez:** uma regra de
  negócio, um limite, um nome de tópico, um formato de evento. Fica num
  lugar e os outros referenciam (`DocumentUploadedEvent.TOPIC`,
  `SearchRequest.MAX_QUERY_LENGTH`).
- **Forma repetida pode, até a terceira vez:** dois métodos parecidos que
  mudam por motivos diferentes ficam separados. Na terceira, junta
  (`support/ChunkFixtures.documentWithChunk` substituiu quatro cópias do
  mesmo auxiliar nos testes).
- **Regra que precisa existir em dois lugares** (em Java e no SQL, como o
  filtro de quem lê um documento) fica com um teste que prova que os dois
  concordam.

## 5. Utilitários

- `shared.util` é só pra **função pura**, sem dependência injetada e sem
  regra de negócio: `DurationFormat`, `ContentHasher`, `Causes`.
  Classe `final`, construtor privado, métodos e campos estáticos.
- Precisa de dependência, de estado ou de configuração? É um serviço, não
  um utilitário.
- Nasce com dois usos, ou com um que esconde um detalhe chato (formatar
  duração, calcular hash em stream).
- Nada de `Utils`/`Helper` genérico: o nome diz o que faz.

## 6. Só o que é preciso agora

- **Sem parâmetro, configuração ou gancho "pra depois".** O futuro mora no
  backlog do `docs/roadmap.md` (retomar a indexação de onde parou, o outbox
  acordado no commit).
- **Configurável** é só o que muda por ambiente ou o que a spec pediu
  (top-k, limiar, janela do histórico, prazos), sempre num `record` de
  `@ConfigurationProperties` validado.
- **Código que ninguém usa sai**, inclusive método que só o teste chama.

## 7. Padrões de projeto

Usar quando o problema existe, e dizer no javadoc qual é. Os que o projeto
usa:

| Padrão | Onde | Pra quê |
| --- | --- | --- |
| Adapter | `S3Integration`, `GeminiEmbeddingIntegration` | Sistema externo atrás da interface do projeto |
| Strategy | `ChatErrorTranslator` (um por provedor), provedor do LLM por configuração | Trocar o comportamento sem `if` por provedor |
| Builder | Lombok `@Builder` em entidades e `record` | Criar objeto com muitos campos sem construtor gigante |
| Máquina de estados | `DocumentLifecycle` | Status só muda por transição permitida (`UPDATE` condicional) |
| Transactional Outbox | `Outbox`, `OutboxPublisher` | Evento e dado na mesma transação (ADR 0013) |
| Interceptor | advisors do `ChatClient` | Tratar erro e limite do provedor em volta da chamada |
| Fake | `FakeEmbeddingIntegration`, LLM fake | Subir e testar sem serviço pago |

Fora: fábrica de uma implementação só, singleton na mão (o Spring já
gerencia), herança pra reaproveitar código (composição primeiro).

## 8. Código limpo

- **Nomes** em inglês, pela intenção, sem abreviação; booleano com
  `is`/`has`; método com verbo.
- **Comentário explica o porquê**, não o quê, e cita a spec ou o ADR quando
  a regra vem de lá. Sem código comentado.
- **Constante com nome**, sem número mágico (`MAX_GROUPS`,
  `PUBLISH_TIMEOUT`).
- **Cláusula de guarda** em vez de `if` aninhado; retorno cedo.
- **Imutável por padrão:** `record`, `List.copyOf`, campo `final`, entidade
  sem setter (o estado muda por método com nome de negócio).
- **Ausência:** coleção vazia em vez de `null`; `Optional` em busca que
  pode não achar; `null` só onde um contrato de fora exige ou num campo
  opcional documentado.

## 9. Erros

- **Uma exceção por caso de negócio**, no pacote `exception`, com a
  mensagem em português pra quem usa a API.
- **HTTP só no `ApiExceptionHandler`**: o serviço lança, o handler traduz
  pra Problem Details.
- **Erro de fornecedor é traduzido na fronteira** (`translator`), e o
  domínio só vê exceções da aplicação.
- **`catch` faz alguma coisa:** traduz, registra o estado ou decide.
  Engolir calado não pode; registrar no log e relançar a mesma exceção
  também não (o erro aparece duas vezes).

## 10. Spring

- Injeção por construtor (`@RequiredArgsConstructor`, campos `final`);
  `@Autowired` só em teste.
- `@Transactional` no serviço, nunca no controller.
- Tempo pelo `Clock` injetado; espera pelo `Sleeper`: o teste controla os
  dois.
- O controller recebe, delega e traduz o resultado em HTTP, sem regra.

## 11. Logs

- Em português, uma linha por acontecimento que importa, com o contexto no
  MDC (`[userId]`, `[conversationId]`, `[documentId]`) e não repetido na
  mensagem.
- **Nunca** o texto da pergunta, do documento ou da reescrita, nem
  segredo: o tamanho, sim.
- `INFO` pro fluxo normal, `WARN` pro que alguém deveria olhar, `ERROR` pra
  falha inesperada. Falha que se repete avisa uma vez e depois de tempos em
  tempos (o publicador do outbox), não a cada tentativa.

## 12. Testes

- **Testam comportamento, não implementação:** o nome (em inglês) diz o
  que acontece, e o javadoc cita o critério da spec (`A3`, `RF7`).
- **Unitário pra regra pura, integração pro fluxo**, com Postgres, Kafka,
  storage e MongoDB de verdade (Testcontainers).
- **Sistema externo vira dublê** (`support/`: fake, roteirizado);
  colaborador interno, Mockito no teste unitário.
- **Em teste de integração, sem `@MockitoBean` ou `@MockitoSpyBean`:** cada
  um muda a chave do cache de contexto e sobe outro conjunto de
  containers. A falha se provoca de verdade (dublê roteirizado, container
  pausado, restrição no banco).
- **Sem espera fixa:** `Awaitility` até a condição, ou `during` quando a
  prova é "nada mudou". O dublê que demora de propósito (o provedor lento
  do teste de timeout) é outra coisa: é o cenário, não a espera do teste.
- **AssertJ**, uma ideia por teste, e o teste tem que falhar pelo motivo
  certo.

## 13. Como a revisão usa esta página

Cada achado aponta a seção que ele fere e uma severidade:

- **bug:** comportamento errado ou caso sem teste;
- **risco:** funciona hoje, mas quebra fácil (concorrência, transação,
  segurança);
- **clareza:** difícil de ler ou de mudar;
- **gosto:** dá pra fazer diferente, mas o atual não fere nada.

Bug e risco viram correção; clareza é decidida um a um; gosto só fica
anotado.
