package com.domainknowledge;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;
import static com.tngtech.archunit.library.dependencies.SlicesRuleDefinition.slices;

import com.tngtech.archunit.core.importer.ImportOption;
import com.tngtech.archunit.junit.AnalyzeClasses;
import com.tngtech.archunit.junit.ArchTest;
import com.tngtech.archunit.lang.ArchRule;

/**
 * Regras de organização do código ({@code docs/sdd.md}) conferidas no build:
 * quebrar uma delas falha o {@code ./gradlew build}, em vez de depender de
 * alguém lembrar na revisão. O ArchUnit lê os {@code .class} compilados; só
 * o código de produção entra.
 */
@AnalyzeClasses(packages = "com.domainknowledge", importOptions = ImportOption.DoNotIncludeTests.class)
class ArchitectureTest {

    /** Spec 003, RNF6 e A8; ADR 0009. */
    @ArchTest
    static final ArchRule aiProvidersOnlyInInfrastructureAi = noClasses()
            .that().resideOutsideOfPackage("..infrastructure.ai..")
            .should().dependOnClassesThat().resideInAnyPackage(
                    "com.google.genai..",
                    "org.springframework.ai.google..",
                    "org.springframework.ai.openai..",
                    "org.springframework.ai.anthropic..",
                    "org.springframework.ai.ollama..",
                    "org.springframework.ai.mistralai..",
                    "org.springframework.ai.bedrock..",
                    "org.springframework.ai.azure..",
                    "org.springframework.ai.vertexai..")
            .because("trocar o provedor do LLM é dependência e propriedades, sem mexer no domínio (ADR 0009)");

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
                    "com.domainknowledge.query..")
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
            .matching("com.domainknowledge.(document|ingestion|indexing|query)..")
            .should().beFreeOfCycles()
            .because("domínio que depende de outro em círculo deixa de poder mudar sozinho");
}
