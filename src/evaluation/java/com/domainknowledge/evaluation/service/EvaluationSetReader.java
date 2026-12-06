package com.domainknowledge.evaluation.service;

import com.domainknowledge.evaluation.exception.InvalidEvaluationSetException;
import com.domainknowledge.evaluation.model.EvaluationSet;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.util.List;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.cfg.CoercionAction;
import tools.jackson.databind.cfg.CoercionInputShape;
import tools.jackson.databind.type.LogicalType;
import tools.jackson.dataformat.yaml.YAMLMapper;

/** Lê o conjunto de avaliação do YAML e recusa o que não mede (spec 007, A9). */
public class EvaluationSetReader {

    /** O conjunto versionado, em {@code src/evaluation/resources}. */
    public static final String DEFAULT_RESOURCE = "evaluation/questions.yaml";

    /**
     * Campo desconhecido é erro (um {@code expectedRule} digitado errado
     * deixaria a pergunta sem regra). Número onde se espera texto também: sem
     * aspas, o YAML lê {@code 702.10} como o número 702.1, e a regra mudaria
     * sem aviso.
     */
    private final ObjectMapper mapper = YAMLMapper.builder()
            .enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
            .withCoercionConfig(LogicalType.Textual, config -> config
                    .setCoercion(CoercionInputShape.Integer, CoercionAction.Fail)
                    .setCoercion(CoercionInputShape.Float, CoercionAction.Fail))
            .build();

    public EvaluationSet read(String resource) {
        EvaluationSet set = parse(resource);
        List<String> problems = set.problems();
        if (!problems.isEmpty()) {
            throw new InvalidEvaluationSetException(resource, problems);
        }
        return set;
    }

    private EvaluationSet parse(String resource) {
        try (InputStream in = getClass().getClassLoader().getResourceAsStream(resource)) {
            if (in == null) {
                throw new InvalidEvaluationSetException(resource, List.of("arquivo não encontrado no classpath"));
            }
            return mapper.readValue(in, EvaluationSet.class);
        } catch (JacksonException e) {
            throw new InvalidEvaluationSetException(resource, e);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
