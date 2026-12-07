package com.domainknowledge.chat.controller;

import com.domainknowledge.chat.model.QuestionRequest;
import com.domainknowledge.chat.model.QuestionResult;
import com.domainknowledge.chat.service.QuestionAnsweringService;
import com.domainknowledge.shared.config.OpenApiConfiguration;
import com.domainknowledge.shared.model.Caller;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Pergunta respondida pelo LLM com os documentos que a pessoa lê (spec 004,
 * RF4), citando as fontes (spec 003).
 */
@Tag(name = OpenApiConfiguration.QUESTIONS)
@RestController
@RequestMapping("/v1/questions")
@RequiredArgsConstructor
class QuestionController {

    private final QuestionAnsweringService questions;

    /** {@code POST}, como a busca: a pergunta vai no corpo, fora da URL e do log de acesso. */
    @Operation(summary = "Fazer uma pergunta avulsa", description = """
            Uma pergunta sem memória: cada chamada é independente. O LLM responde só com os trechos \
            relevantes dos documentos que a pessoa pode ler e cita cada um ([1], [2] no texto; o trecho em \
            sources). Sem trecho relevante, a resposta é answered: false e "Não encontrei essa informação \
            nos documentos.", sem chamar o LLM. Pra perguntas em sequência, use uma conversa.""")
    @PostMapping
    QuestionResult ask(@Valid @RequestBody QuestionRequest request, Caller caller) {
        return questions.answer(request, caller);
    }
}
