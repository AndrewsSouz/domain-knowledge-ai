package com.domainknowledge;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noFields;

import com.domainknowledge.support.IntegrationTest;
import com.tngtech.archunit.core.importer.ImportOption;
import com.tngtech.archunit.junit.AnalyzeClasses;
import com.tngtech.archunit.junit.ArchTest;
import com.tngtech.archunit.lang.ArchRule;
import java.time.Duration;
import java.util.concurrent.TimeUnit;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;

/**
 * Regras do código de teste ({@code docs/boas-praticas.md} §12), conferidas
 * no build como as do {@link ArchitectureTest}. Ficam numa classe à parte
 * porque leem só os testes: as regras de produção valem pros mesmos pacotes
 * e não podem pegar os testes.
 */
@AnalyzeClasses(packages = "com.domainknowledge", importOptions = ImportOption.OnlyIncludeTests.class)
class TestCodeArchitectureTest {

    /**
     * O teste espera a condição (Awaitility, relógio controlado), nunca um
     * tempo fixo. A exceção são os servidores HTTP falsos dos testes de
     * timeout do LLM, que demoram de propósito pra simular o provedor lento
     * (revisão da fatia 7, R20).
     */
    @ArchTest
    static final ArchRule testsDoNotSleep = noClasses()
            .that().haveNameNotMatching(".*\\.(GeminiChatClientTest|OpenAiCompatibleChatClientTest)(\\$.*)?")
            .should().callMethod(Thread.class, "sleep", long.class)
            .orShould().callMethod(Thread.class, "sleep", long.class, int.class)
            .orShould().callMethod(Thread.class, "sleep", Duration.class)
            .orShould().callMethod(TimeUnit.class, "sleep", long.class)
            .because("espera fixa deixa o teste lento e instável (docs/boas-praticas.md §12)");

    /** O teste de integração usa as peças de verdade; dublê só nos de fatia ({@code @WebMvcTest}). */
    @ArchTest
    static final ArchRule integrationTestsWithoutMockBeans = noFields()
            .that().areDeclaredInClassesThat().areAnnotatedWith(IntegrationTest.class)
            .should().beAnnotatedWith(MockitoBean.class)
            .orShould().beAnnotatedWith(MockitoSpyBean.class)
            .because("teste de integração com dublê não prova a integração (docs/boas-praticas.md §12)");

    @ArchTest
    static final ArchRule integrationTestClassesWithoutMockBeans = noClasses()
            .that().areAnnotatedWith(IntegrationTest.class)
            .should().beAnnotatedWith(MockitoBean.class)
            .orShould().beAnnotatedWith(MockitoSpyBean.class)
            .because("teste de integração com dublê não prova a integração (docs/boas-praticas.md §12)");
}
