package com.domainknowledge.shared.util;

import java.util.Collection;
import java.util.Collections;
import java.util.Locale;
import java.util.SortedSet;
import java.util.TreeSet;

/**
 * Nomes de grupo num formato só (spec 004, RF1): sem espaço nas pontas, em
 * minúsculas, sem vazios nem repetidos. Vale no cabeçalho do gateway e no
 * upload, pra que {@code RH} no cabeçalho leia o documento do grupo
 * {@code rh}. Um valor com vírgulas conta como vários grupos. Em ordem
 * alfabética, pra resposta e banco saírem sempre iguais.
 */
public final class GroupNames {

    private GroupNames() {
    }

    public static SortedSet<String> normalize(Collection<String> values) {
        SortedSet<String> groups = new TreeSet<>();
        for (String value : values) {
            if (value == null) {
                continue;
            }
            for (String part : value.split(",")) {
                String group = part.strip().toLowerCase(Locale.ROOT);
                if (!group.isEmpty()) {
                    groups.add(group);
                }
            }
        }
        return Collections.unmodifiableSortedSet(groups);
    }
}
