package com.domainknowledge.chat.controller;

import static com.domainknowledge.support.IngestionFixtures.TEST_CALLER;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.domainknowledge.chat.exception.UnreadableAnswerException;
import com.domainknowledge.chat.model.AnswerSource;
import com.domainknowledge.chat.model.QuestionRequest;
import com.domainknowledge.chat.model.QuestionResult;
import com.domainknowledge.chat.service.QuestionAnsweringService;
import com.domainknowledge.infrastructure.ai.exception.ChatQuotaExhaustedException;
import com.domainknowledge.infrastructure.ai.exception.ChatRateLimitedException;
import com.domainknowledge.infrastructure.ai.exception.ChatUnavailableException;
import com.domainknowledge.retrieval.exception.InvalidSearchException;
import com.domainknowledge.shared.model.Caller;
import com.domainknowledge.support.ApiClient;
import com.domainknowledge.support.WebMvcGatewayIdentity;
import java.time.Duration;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

/** Spec 003: o contrato HTTP de {@code POST /v1/questions} (A4 e A6). */
@WebMvcTest(QuestionController.class)
@Import(WebMvcGatewayIdentity.class)
class QuestionControllerTest {

    @Autowired
    MockMvcTester mvc;

    @MockitoBean
    QuestionAnsweringService questions;

    @Test
    void returnsTheAnswerWithTheSources() {
        UUID documentId = UUID.randomUUID();
        QuestionRequest request = QuestionRequest.builder().question("como funciona trample?").topK(5).build();
        when(questions.answer(request, TEST_CALLER))
                .thenReturn(QuestionResult.builder().answered(true).answer("Trample permite... [1]")
                        .sources(List.of(AnswerSource.builder()
                                .number(1).documentId(documentId).documentTitle("Regras 702").chunkIndex(9)
                                .pageStart(7).pageEnd(8).score(0.83).content("702.19. Trample")
                                .build()))
                        .build());

        MvcTestResult result = post("""
                {"question": "como funciona trample?", "topK": 5}""");

        assertThat(result).hasStatusOk();
        assertThat(result).bodyJson().extractingPath("$.answered").isEqualTo(true);
        assertThat(result).bodyJson().extractingPath("$.answer").isEqualTo("Trample permite... [1]");
        assertThat(result).bodyJson().extractingPath("$.sources[0].number").isEqualTo(1);
        assertThat(result).bodyJson().extractingPath("$.sources[0].documentId").isEqualTo(documentId.toString());
        assertThat(result).bodyJson().extractingPath("$.sources[0].documentTitle").isEqualTo("Regras 702");
        assertThat(result).bodyJson().extractingPath("$.sources[0].pageStart").isEqualTo(7);
        assertThat(result).bodyJson().extractingPath("$.sources[0].score").isEqualTo(0.83);
        assertThat(result).bodyJson().extractingPath("$.sources[0].content").isEqualTo("702.19. Trample");
    }

    /** Spec 004, RF4: a pessoa dos cabeçalhos chega à pergunta, com os grupos normalizados. */
    @Test
    void asksAsWhoIsAsking() {
        Caller ana = Caller.builder().id("ana").groups(Set.of("rh")).build();
        QuestionRequest request = QuestionRequest.builder().question("qual o bônus?").build();
        when(questions.answer(request, ana)).thenReturn(QuestionResult.notFound());

        MvcTestResult result = mvc.post().uri("/v1/questions").contentType(MediaType.APPLICATION_JSON)
                .header(ApiClient.USER_HEADER, "ana").header(ApiClient.GROUPS_HEADER, " RH ")
                .content("""
                        {"question": "qual o bônus?"}""")
                .exchange();

        assertThat(result).hasStatusOk();
        verify(questions).answer(request, ana);
    }

    @Test
    void notFoundIsStill200() {
        when(questions.answer(any(QuestionRequest.class), any())).thenReturn(QuestionResult.notFound());

        MvcTestResult result = post("""
                {"question": "receita de bolo de cenoura"}""");

        assertThat(result).hasStatusOk();
        assertThat(result).bodyJson().extractingPath("$.answered").isEqualTo(false);
        assertThat(result).bodyJson().extractingPath("$.answer").isEqualTo(QuestionResult.NOT_FOUND);
        assertThat(result).bodyJson().extractingPath("$.sources").asArray().isEmpty();
    }

    /** A4: pergunta vazia ou longa demais → 400 com a mensagem do campo, sem chamar o serviço. */
    @Test
    void invalidQuestionAnswers400() {
        MvcTestResult blank = post("""
                {"question": "  "}""");
        assertThat(blank).hasStatus(HttpStatus.BAD_REQUEST).hasContentType(MediaType.APPLICATION_PROBLEM_JSON);
        assertThat(blank).bodyJson().extractingPath("$.detail").isEqualTo("A pergunta (question) não pode ficar vazia");

        MvcTestResult tooLong = post("""
                {"question": "%s"}""".formatted("a".repeat(2001)));
        assertThat(tooLong).hasStatus(HttpStatus.BAD_REQUEST);
        assertThat(tooLong).bodyJson().extractingPath("$.detail")
                .isEqualTo("A pergunta (question) passa do limite de 2000 caracteres");

        assertThat(post("{}")).hasStatus(HttpStatus.BAD_REQUEST);
        verifyNoInteractions(questions);
    }

    /** A4: {@code topK} fora da faixa → 400 com o máximo. */
    @Test
    void topKOutOfRangeAnswers400() {
        when(questions.answer(any(QuestionRequest.class), any())).thenThrow(new InvalidSearchException("O topK deve ficar entre 1 e 20"));

        MvcTestResult result = post("""
                {"question": "trample", "topK": 0}""");

        assertThat(result).hasStatus(HttpStatus.BAD_REQUEST);
        assertThat(result).bodyJson().extractingPath("$.detail").isEqualTo("O topK deve ficar entre 1 e 20");
    }

    /** A6: limite longo do provedor → 503 com Retry-After em segundos inteiros, pra cima. */
    @Test
    void rateLimitedAnswers503WithRetryAfter() {
        when(questions.answer(any(QuestionRequest.class), any())).thenThrow(new ChatRateLimitedException(Duration.ofMillis(33_200), null));

        MvcTestResult result = post("""
                {"question": "trample"}""");

        assertThat(result).hasStatus(HttpStatus.SERVICE_UNAVAILABLE);
        assertThat(result).hasHeader(HttpHeaders.RETRY_AFTER, "34");
        assertThat(result).bodyJson().extractingPath("$.title").isEqualTo("Provedor do LLM no limite");
    }

    @Test
    void dailyQuotaAnswers503() {
        when(questions.answer(any(QuestionRequest.class), any())).thenThrow(new ChatQuotaExhaustedException(null));

        MvcTestResult result = post("""
                {"question": "trample"}""");

        assertThat(result).hasStatus(HttpStatus.SERVICE_UNAVAILABLE);
        assertThat(result).doesNotContainHeader(HttpHeaders.RETRY_AFTER);
        assertThat(result).bodyJson().extractingPath("$.title").isEqualTo("Cota do provedor do LLM esgotada");
    }

    @Test
    void providerDownAnswers503() {
        when(questions.answer(any(QuestionRequest.class), any())).thenThrow(new ChatUnavailableException(new RuntimeException("timeout")));

        MvcTestResult result = post("""
                {"question": "trample"}""");

        assertThat(result).hasStatus(HttpStatus.SERVICE_UNAVAILABLE);
        assertThat(result).bodyJson().extractingPath("$.title").isEqualTo("Provedor do LLM indisponível");
    }

    /** A6: resposta fora do formato → 502. */
    @Test
    void unreadableAnswerAnswers502() {
        when(questions.answer(any(QuestionRequest.class), any())).thenThrow(new UnreadableAnswerException("JSON inválido"));

        MvcTestResult result = post("""
                {"question": "trample"}""");

        assertThat(result).hasStatus(HttpStatus.BAD_GATEWAY);
        assertThat(result).bodyJson().extractingPath("$.title").isEqualTo("Resposta do LLM fora do formato");
    }

    private MvcTestResult post(String body) {
        return mvc.post().uri("/v1/questions").contentType(MediaType.APPLICATION_JSON).content(body).exchange();
    }
}
