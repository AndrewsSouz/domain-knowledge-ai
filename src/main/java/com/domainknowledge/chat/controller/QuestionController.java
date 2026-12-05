package com.domainknowledge.chat.controller;

import com.domainknowledge.chat.model.QuestionRequest;
import com.domainknowledge.chat.model.QuestionResult;
import com.domainknowledge.chat.service.QuestionAnsweringService;
import com.domainknowledge.shared.model.Caller;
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
@RestController
@RequestMapping("/v1/questions")
@RequiredArgsConstructor
class QuestionController {

    private final QuestionAnsweringService questions;

    /** {@code POST}, como a busca: a pergunta vai no corpo, fora da URL e do log de acesso. */
    @PostMapping
    QuestionResult ask(@Valid @RequestBody QuestionRequest request, Caller caller) {
        return questions.answer(request, caller);
    }
}
