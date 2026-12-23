package com.melltok.config

import com.melltok.controller.ApiErrorResponse
import io.swagger.v3.oas.models.Components
import io.swagger.v3.oas.models.OpenAPI
import io.swagger.v3.oas.models.info.Info
import io.swagger.v3.oas.models.media.Content
import io.swagger.v3.oas.models.media.MediaType
import io.swagger.v3.oas.models.media.Schema
import io.swagger.v3.oas.models.responses.ApiResponse
import io.swagger.v3.oas.models.security.SecurityRequirement
import io.swagger.v3.oas.models.security.SecurityScheme
import org.springdoc.core.customizers.OpenApiCustomizer
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration

@Configuration
class OpenApiConfig {
    @Bean
    fun mellTokOpenApi(): OpenAPI = OpenAPI()
        .info(
            Info()
                .title("MellTok API")
                .version("1.0.0")
                .description("Backend contract for the MellTok web client, importer, and admin tools.")
        )
        .components(
            Components().addSecuritySchemes(
                "cookieAuth",
                SecurityScheme().type(SecurityScheme.Type.APIKEY).`in`(SecurityScheme.In.COOKIE).name("melltok_session")
                    .description("For unsafe methods send X-MellTok-Request: 1.")
            ).addSecuritySchemes(
                "bearerAuth",
                SecurityScheme()
                    .type(SecurityScheme.Type.HTTP)
                    .scheme("bearer")
                    .bearerFormat("JWT")
            )
        )
        .addSecurityItem(SecurityRequirement().addList("cookieAuth"))
        .addSecurityItem(SecurityRequirement().addList("bearerAuth"))

    @Bean
    fun commonErrorResponses(): OpenApiCustomizer = OpenApiCustomizer { openApi ->
        val errorSchema = Schema<Any>().`$ref`("#/components/schemas/${ApiErrorResponse::class.simpleName}")
        val errorContent = Content().addMediaType(
            org.springframework.http.MediaType.APPLICATION_JSON_VALUE,
            MediaType().schema(errorSchema)
        )

        openApi.paths.orEmpty().forEach { (path, pathItem) ->
            pathItem.readOperations().forEach { operation ->
                operation.addSecurityItem(SecurityRequirement().addList("cookieAuth"))
                operation.addSecurityItem(SecurityRequirement().addList("bearerAuth"))
                val responses = operation.responses
                responses.addApiResponse("400", ApiResponse().description("Некорректный запрос").content(errorContent))
                responses.addApiResponse("401", ApiResponse().description("Требуется авторизация").content(errorContent))
                responses.addApiResponse("403", ApiResponse().description("Недостаточно прав").content(errorContent))
                if (path.contains("{id}")) {
                    responses.addApiResponse("404", ApiResponse().description("Ресурс не найден").content(errorContent))
                }
                responses.addApiResponse("429", ApiResponse().description("Слишком много запросов").content(errorContent))
                responses.addApiResponse("500", ApiResponse().description("Внутренняя ошибка сервера").content(errorContent))
            }
        }
    }
}
