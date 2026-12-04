package com.domainknowledge.indexing.config;

import com.domainknowledge.infrastructure.ai.config.EmbeddingProperties;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.InitializingBean;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * Confere na subida se a dimensão configurada ({@code ai.embedding.dimensions})
 * é a mesma da coluna {@code chunk.embedding} (plan 002 §10). Diferente, a
 * aplicação não sobe: senão a subida passa e cada documento falha na hora de
 * gravar os trechos, com um erro do banco difícil de ligar à causa.
 *
 * <p>A dimensão vem da própria coluna ({@code vector(768)}): no pgvector, o
 * modificador do tipo ({@code atttypmod}) é a dimensão. Assim o número fica
 * escrito só na migration e no {@code application.yml}.
 *
 * <p>O {@code JdbcClient} só fica pronto depois do Flyway, então a tabela já
 * existe quando a checagem roda.
 */
@Slf4j
@Component
@RequiredArgsConstructor
class EmbeddingDimensionCheck implements InitializingBean {

    private final JdbcClient jdbcClient;
    private final EmbeddingProperties properties;

    @Override
    public void afterPropertiesSet() {
        int columnDimensions = jdbcClient.sql("""
                        select atttypmod
                          from pg_attribute
                         where attrelid = 'chunk'::regclass and attname = 'embedding'
                        """)
                .query(Integer.class)
                .single();
        if (columnDimensions != properties.dimensions()) {
            throw new IllegalStateException(("A coluna chunk.embedding guarda vetores de %d dimensões, mas "
                    + "ai.embedding.dimensions é %d. Trocar de dimensão exige uma migration nova e reindexar "
                    + "os documentos.").formatted(columnDimensions, properties.dimensions()));
        }
        log.info("Dimensão do embedding conferida com o banco: {}", columnDimensions);
    }
}
