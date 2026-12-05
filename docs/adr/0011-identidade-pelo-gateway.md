# ADR 0011 — Identidade e grupos pelo cabeçalho do gateway, sem autenticação na aplicação

- **Status:** aceito
- **Data:** 2026-12-04
- **Spec:** 004-permissao §6, item 1; RF1 e RNF3

## Contexto

A partir da 0.4.0, cada pessoa só pode ler os documentos dos grupos dela,
e a busca filtra os trechos por isso. A aplicação precisa saber, em cada
requisição, quem está chamando e de quais grupos essa pessoa participa.

Numa empresa, quem responde isso é o serviço de identidade (Keycloak,
Entra ID, Okta...), na frente de um gateway por onde passam todas as
requisições. Login, senha, cadastro de usuários, MFA e limite de
requisições por usuário ficam ali, uma vez pra todos os sistemas. Repetir
isso dentro de cada aplicação é código caro de manter e fácil de errar.

## Decisão

- A aplicação **não autentica**. Ela recebe a identidade pronta em dois
  cabeçalhos, postos pelo gateway depois de autenticar a pessoa:
  `X-User-Id` (quem é) e `X-User-Groups` (grupos, separados por vírgula).
  Os nomes são configuráveis.
- Sem `X-User-Id`, a requisição não passou pelo gateway: `401`. Os
  endpoints do Actuator ficam abertos, porque quem chama é a
  infraestrutura.
- A leitura dos cabeçalhos usa a pré-autenticação do **Spring Security**
  (`RequestHeaderAuthenticationFilter`), feita pra esse cenário. Só
  `shared.security` e a configuração dele conhecem o Spring Security; os
  domínios recebem a pessoa como um parâmetro (`Caller`), e um teste de
  arquitetura confere isso.
- **Requisito de implantação:** a aplicação só pode ser alcançada pelo
  gateway (rede privada, regra de firewall ou *service mesh*), e o gateway
  apaga esses cabeçalhos quando eles chegam do cliente, antes de pôr os
  dele.

## Alternativas consideradas

- **Token JWT validado pela aplicação** (o gateway repassa o token, e a
  aplicação confere a assinatura com a chave pública do serviço de
  identidade): não depende de a rede estar fechada, porque um token forjado
  não passa na assinatura. Custa configurar um emissor de token até na
  demo local. É a evolução natural: com o Spring Security já na frente,
  vira `oauth2ResourceServer()` na mesma configuração, sem mexer nos
  domínios.
- **Autenticação na própria aplicação** (usuários e senhas no banco, login
  emitindo token): a aplicação viraria também um sistema de login, com
  todo o cuidado que isso pede, só pra ter quem é a pessoa.
- **Keycloak no `docker compose`:** demo mais realista, mas é mais um
  container pesado numa máquina de desenvolvimento modesta, pra mostrar
  algo que não é o assunto do projeto.
- **Filtro próprio, sem Spring Security:** menos dependência, mas a troca
  por JWT depois exigiria trazer o Spring Security de qualquer jeito e
  reescrever o filtro.

## Consequências

- Exposta sem o gateway, a aplicação confia em qualquer cabeçalho: quem
  alcança a porta forja a identidade. O requisito de implantação acima não
  é opcional.
- A aplicação não cadastra grupos: confia no que o gateway manda. No
  upload, só aceita dar acesso a grupos que a própria pessoa tem, o que
  também barra grupo escrito errado.
- Testes e demo mandam os cabeçalhos direto, sem serviço de identidade
  nenhum.
- Limite de requisições por usuário fica no gateway, que é quem já conhece
  a pessoa.
