package com.melltok.config

import org.hibernate.boot.model.FunctionContributions
import org.hibernate.boot.model.FunctionContributor
import org.hibernate.dialect.PostgreSQLDialect
import org.hibernate.type.StandardBasicTypes

/** Exact, case-insensitive membership in the existing comma-separated tags column. */
class TagFunctionContributor : FunctionContributor {
    override fun contributeFunctions(functions: FunctionContributions) {
        val pattern = if (functions.dialect is PostgreSQLDialect) {
            // Keep the expression identical to the V16 GIN index.
            "(regexp_split_to_array(lower(trim(coalesce(?1,''))), '[[:space:]]*,[[:space:]]*') @> array[cast(?2 as text)])"
        } else {
            // H2 in PostgreSQL mode. Neither wildcards nor regexp characters in the input have special meaning.
            """(locate(',' || ?2 || ',', regexp_replace(',' || lower(coalesce(?1,'')) || ',', '\s*,\s*', ',', 'g')) > 0)"""
        }
        functions.functionRegistry.registerPattern("melltok_has_tag", pattern,
            functions.typeConfiguration.basicTypeRegistry.resolve(StandardBasicTypes.BOOLEAN))
    }
}
