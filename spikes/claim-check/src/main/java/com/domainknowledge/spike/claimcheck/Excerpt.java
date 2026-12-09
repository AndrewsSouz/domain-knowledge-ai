package com.domainknowledge.spike.claimcheck;

import lombok.Builder;

/** Trecho recuperado pela busca, com o número que a resposta cita. */
@Builder
record Excerpt(int number, String title, Integer page, String content) {
}
