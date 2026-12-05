package com.domainknowledge;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.classes;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;
import static com.tngtech.archunit.library.dependencies.SlicesRuleDefinition.slices;

import com.tngtech.archunit.core.importer.ImportOption;
import com.tngtech.archunit.junit.AnalyzeClasses;
import com.tngtech.archunit.junit.ArchTest;
import com.tngtech.archunit.lang.ArchRule;
import java.util.stream.Stream;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.bind.annotation.RestControllerAdvice;

/**
 * Regras de organização do código ({@code docs/sdd.md}) conferidas no build:
 * quebrar uma delas falha o {@code ./gradlew build}, em vez de depender de
 * alguém lembrar na revisão. O ArchUnit lê os {@code .class} compilados; só
 * o código de produção entra.
 */
@AnalyzeClasses(packages = "com.domainknowledge", importOptions = ImportOption.DoNotIncludeTests.class)
class ArchitectureTest {

    /** Os papéis da tabela do {@code docs/sdd.md}: o último nível de todo pacote. */
    private static final String[] ROLES = {
        "model", "exception", "repository", "service", "integration", "messaging",
        "controller", "handler", "advisor", "translator", "config", "health", "util",
        "security", "observability"};

    /**
     * Toda classe mora em {@code <domínio>.<papel>} ou
     * {@code infrastructure.<sistema>.<papel>}, com o papel da tabela. Só a
     * classe que sobe a aplicação fica na raiz.
     */
    @ArchTest
    static final ArchRule everyClassHasARole = classes()
            .that().resideOutsideOfPackage("com.domainknowledge")
            .should().resideInAnyPackage(Stream.of(ROLES)
                    .flatMap(role -> Stream.of(
                            "com.domainknowledge.[document|ingestion|indexing|retrieval|chat|shared]." + role,
                            "com.domainknowledge.infrastructure.*." + role))
                    .toArray(String[]::new))
            .because("o pacote diz o papel da classe (tabela no docs/sdd.md)");

    @ArchTest
    static final ArchRule controllersInController = classes()
            .that().areAnnotatedWith(RestController.class)
            .should().resideInAPackage("..controller");

    @ArchTest
    static final ArchRule exceptionHandlersInHandler = classes()
            .that().areAnnotatedWith(RestControllerAdvice.class)
            .should().resideInAPackage("..handler")
            .because("tratamento de erro transversal não é endpoint");

    @ArchTest
    static final ArchRule configurationInConfig = classes()
            .that().areAnnotatedWith(Configuration.class).or().areAnnotatedWith(ConfigurationProperties.class)
            .should().resideInAPackage("..config");

    /** Spec 003, RNF6 e A8; ADR 0009. */
    @ArchTest
    static final ArchRule aiProvidersOnlyInInfrastructureAi = noClasses()
            .that().resideOutsideOfPackage("..infrastructure.ai..")
            .should().dependOnClassesThat().resideInAnyPackage(
                    "com.google.genai..",
                    "com.openai..",
                    "org.springframework.ai.google..",
                    "org.springframework.ai.openai..",
                    "org.springframework.ai.anthropic..",
                    "org.springframework.ai.ollama..",
                    "org.springframework.ai.mistralai..",
                    "org.springframework.ai.bedrock..",
                    "org.springframework.ai.azure..",
                    "org.springframework.ai.vertexai..")
            .because("trocar o provedor do LLM é dependência e propriedades, sem mexer no domínio (ADR 0009)");

    /** ADR 0010: a recuperação não sabe que existe LLM. */
    @ArchTest
    static final ArchRule retrievalDoesNotKnowChat = noClasses()
            .that().resideInAPackage("com.domainknowledge.retrieval..")
            .should().dependOnClassesThat().resideInAPackage("com.domainknowledge.chat..")
            .because("a recuperação vale sozinha (/v1/search); a resposta pelo LLM é que depende dela (ADR 0010)");

    /** ADR 0010: o LLM só aparece no chat e na infraestrutura que o configura. */
    @ArchTest
    static final ArchRule chatClientOnlyInChat = noClasses()
            .that().resideOutsideOfPackages("com.domainknowledge.chat..", "com.domainknowledge.infrastructure.ai..")
            .should().dependOnClassesThat().resideInAPackage("org.springframework.ai.chat..")
            .because("só a resposta usa o LLM; a recuperação e o resto não (ADR 0010)");

    /** ADR 0010: os trechos chegam ao chat pela recuperação, já filtrados pelo limiar. */
    @ArchTest
    static final ArchRule chatGetsChunksOnlyThroughRetrieval = noClasses()
            .that().resideInAPackage("com.domainknowledge.chat..")
            .should().dependOnClassesThat().resideInAnyPackage(
                    "com.domainknowledge.indexing.service..",
                    "com.domainknowledge.indexing.repository..",
                    "com.domainknowledge.infrastructure.ai.service..",
                    "com.domainknowledge.infrastructure.ai.integration..")
            .because("quem busca e decide o que é relevante é o retrieval (ADR 0010)");

    /** ADR 0011: trocar o cabeçalho do gateway por JWT mexe só aqui, nunca nos domínios. */
    @ArchTest
    static final ArchRule springSecurityOnlyInSharedSecurity = noClasses()
            .that().resideOutsideOfPackages("com.domainknowledge.shared.security..", "com.domainknowledge.shared.config..")
            .should().dependOnClassesThat().resideInAPackage("org.springframework.security..")
            .because("os domínios recebem quem chama como parâmetro (Caller), sem conhecer o Spring Security (ADR 0011)");

    @ArchTest
    static final ArchRule s3SdkOnlyInStorage = noClasses()
            .that().resideOutsideOfPackage("..infrastructure.storage..")
            .should().dependOnClassesThat().resideInAPackage("software.amazon.awssdk..")
            .because("o storage fica atrás da ObjectStorage (ADR 0005)");

    @ArchTest
    static final ArchRule kafkaOnlyInMessagingAndConfig = noClasses()
            .that().resideOutsideOfPackages("..messaging..", "..config..", "..infrastructure.kafka..")
            .should().dependOnClassesThat().resideInAnyPackage("org.apache.kafka..", "org.springframework.kafka..")
            .because("o Kafka fica num adaptador por domínio (messaging), e a regra de negócio não o conhece");

    @ArchTest
    static final ArchRule infrastructureDoesNotKnowTheDomains = noClasses()
            .that().resideInAPackage("..infrastructure..")
            .should().dependOnClassesThat().resideInAnyPackage(
                    "com.domainknowledge.document..",
                    "com.domainknowledge.ingestion..",
                    "com.domainknowledge.indexing..",
                    "com.domainknowledge.retrieval..",
                    "com.domainknowledge.chat..")
            .because("infrastructure fala com sistemas externos; quem usa é o domínio, nunca o contrário");

    @ArchTest
    static final ArchRule nobodyDependsOnControllers = noClasses()
            .that().resideOutsideOfPackage("..controller..")
            .should().dependOnClassesThat().resideInAPackage("..controller..")
            .because("o controller é a porta de entrada HTTP; a regra de negócio não depende dela");

    @ArchTest
    static final ArchRule modelsAreJustData = noClasses()
            .that().resideInAPackage("..model..")
            .should().dependOnClassesThat().resideInAnyPackage(
                    "..service..", "..repository..", "..controller..", "..integration..", "..messaging..")
            .because("model é dado: não chama serviço, banco nem sistema externo");

    @ArchTest
    static final ArchRule repositoriesDoNotCallServices = noClasses()
            .that().resideInAPackage("..repository..")
            .should().dependOnClassesThat().resideInAnyPackage("..service..", "..controller..")
            .because("o repositório só acessa o banco");

    @ArchTest
    static final ArchRule domainsWithoutCycles = slices()
            .matching("com.domainknowledge.(document|ingestion|indexing|retrieval|chat)..")
            .should().beFreeOfCycles()
            .because("domínio que depende de outro em círculo deixa de poder mudar sozinho");
}
