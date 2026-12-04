package com.domainknowledge.query.controller;

import com.domainknowledge.query.model.QuestionRequest;
import com.domainknowledge.query.model.QuestionResult;
import com.domainknowledge.query.service.QuestionAnsweringService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Pergunta respondida pelo LLM com os documentos, citando as fontes (spec 003). */
@RestController
@RequestMapping("/v1/questions")
@RequiredArgsConstructor
class QuestionController {

    private final QuestionAnsweringService questions;

    /** {@code POST}, como a busca: a pergunta vai no corpo, fora da URL e do log de acesso. */
    @PostMapping
    QuestionResult ask(@Valid @RequestBody QuestionRequest request) {
        return questions.answer(request);
    }
}
