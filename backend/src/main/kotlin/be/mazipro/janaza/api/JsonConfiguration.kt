package be.mazipro.janaza.api

import org.springframework.boot.jackson.autoconfigure.JsonMapperBuilderCustomizer
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import tools.jackson.databind.cfg.CoercionAction
import tools.jackson.databind.cfg.CoercionInputShape
import tools.jackson.databind.type.LogicalType

/**
 * Strict JSON types in request bodies (API conventions): `allow-coercion-of-scalars: false` (application.yaml) refuses a
 * string for a number or a boolean; this refuses the reverse, a number or a boolean for a string. `{"token": 42}` or
 * `{"reminderTime": 18}` is then an invalid value of that property, never the string "42".
 */
@Configuration(proxyBeanMethods = false)
class JsonConfiguration {
    @Bean
    fun strictStrings(): JsonMapperBuilderCustomizer =
        JsonMapperBuilderCustomizer { builder ->
            builder.withCoercionConfig(LogicalType.Textual) { config ->
                listOf(CoercionInputShape.Integer, CoercionInputShape.Float, CoercionInputShape.Boolean).forEach {
                    config.setCoercion(it, CoercionAction.Fail)
                }
            }
        }
}
