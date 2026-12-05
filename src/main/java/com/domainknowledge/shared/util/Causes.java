package com.domainknowledge.shared.util;

import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.stream.Stream;

/**
 * A cadeia de causas de uma exceção. Framework e SDK embrulham a falha de
 * verdade (a do provedor, a do banco, a do parser) em exceções próprias, e
 * quem trata procura a original descendo pela cadeia.
 */
public final class Causes {

    /** Teto contra cadeia circular: uma causa que aponta pra uma exceção de cima. */
    private static final int MAX_DEPTH = 20;

    private Causes() {
    }

    /** A exceção e as causas dela, da mais externa à raiz. */
    public static List<Throwable> chain(Throwable error) {
        return Stream.iterate(error, Objects::nonNull, Throwable::getCause).limit(MAX_DEPTH).toList();
    }

    /** A primeira exceção da cadeia que é do tipo pedido. */
    public static <T extends Throwable> Optional<T> find(Throwable error, Class<T> type) {
        return chain(error).stream().filter(type::isInstance).map(type::cast).findFirst();
    }
}
