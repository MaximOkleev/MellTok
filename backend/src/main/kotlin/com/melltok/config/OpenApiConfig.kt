package com.melltok.config

import com.melltok.controller.ApiErrorResponse
import io.swagger.v3.core.converter.ModelConverters
import io.swagger.v3.oas.models.Components
import io.swagger.v3.oas.models.OpenAPI
import io.swagger.v3.oas.models.Operation
import io.swagger.v3.oas.models.PathItem
import io.swagger.v3.oas.models.headers.Header
import io.swagger.v3.oas.models.media.BinarySchema
import io.swagger.v3.oas.models.media.StringSchema
import io.swagger.v3.oas.models.parameters.HeaderParameter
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
class OpenApiConfig(private val access: AccessPolicy) {
    @Bean
    fun mellTokOpenApi(): OpenAPI = OpenAPI()
        .info(
            Info()
                .title("MellTok API")
                .version("1.0.0")
                .description("Backend contract for the MellTok web client, importer, and admin tools.")
        )
        .addSecurityItem(SecurityRequirement().addList("bearerAuth"))
        .addSecurityItem(SecurityRequirement().addList("cookieAuth"))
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
            ).addSecuritySchemes(
                "importAuth", SecurityScheme().type(SecurityScheme.Type.APIKEY)
                    .`in`(SecurityScheme.In.HEADER).name("X-Import-Token")
            )
        )

    private val anonymous = setOf("/api/auth/login", "/api/auth/register", "/api/auth/access-mode", "/api/auth/logout")
    private val guestVideos = setOf("{id}", "{id}/file", "{id}/preview", "{id}/thumbnail-sheet",
        "{id}/impression", "feed", "latest", "popular", "search", "category", "tag")

    private fun describeAccess(path: String, method: PathItem.HttpMethod, op: Operation) {
        val adminMedia = path.startsWith("/api/admin/media/")
        op.parameters = op.parameters.orEmpty().filterNot {
            it.`in` == "header" && it.name.lowercase() in setOf("authorization", "x-import-token")
        }.toMutableList()
        op.security = mutableListOf()
        if (path.startsWith("/internal")) {
            op.addSecurityItem(SecurityRequirement().addList("importAuth"))
            return
        }
        if (adminMedia) op.parameters.firstOrNull { it.name == "grant" }?.required = true
        if (path !in anonymous && !(adminMedia && !access.closed)) {
            op.addSecurityItem(SecurityRequirement().addList("cookieAuth"))
            op.addSecurityItem(SecurityRequirement().addList("bearerAuth"))
            if (!access.closed && path.startsWith("/api/videos/") && path.removePrefix("/api/videos/") in guestVideos)
                op.addSecurityItem(SecurityRequirement())
        }
        if (method !in setOf(PathItem.HttpMethod.GET, PathItem.HttpMethod.HEAD, PathItem.HttpMethod.OPTIONS)) {
            val always = method == PathItem.HttpMethod.POST && path.startsWith("/api/auth/")
            op.addParametersItem(HeaderParameter().name("X-MellTok-Request").required(always)
                .schema(StringSchema()._enum(listOf("1")))
                .description("Required for auth POSTs, requests with a session cookie or Origin. Origin must be allowed."))
        }
    }

    private fun describeMedia(op: Operation, video: Boolean) {
        val binary = Content()
        val types = if (video) listOf("video/mp4", "video/webm", "video/quicktime", "application/octet-stream")
                    else listOf("image/jpeg")
        types.forEach { binary.addMediaType(it, MediaType().schema(BinarySchema())) }
        fun response(description: String, range: Boolean, hasBody: Boolean): ApiResponse {
            val result = ApiResponse().description(description)
            if (hasBody) {
                result.content(binary)
                result.addHeaderObject("Content-Length", Header().schema(Schema<Long>().type("integer").format("int64")))
            }
            if (video) result.addHeaderObject("Accept-Ranges", Header().schema(StringSchema().example("bytes")))
            if (range) result.addHeaderObject("Content-Range", Header().schema(StringSchema()
                .example(if (hasBody) "bytes 2-5/10" else "bytes */10")))
            return result
        }
        op.responses.addApiResponse("200", response("Full file", false, true))
        if (video) {
            op.parameters.removeIf { it.`in` == "header" && it.name.removePrefix("!").equals("Range", true) }
            op.addParametersItem(HeaderParameter().name("Range").required(false)
                .schema(StringSchema().example("bytes=2-5")).description("One byte range. Omit for a full response."))
            op.responses.addApiResponse("206", response("Partial content", true, true))
            op.responses.addApiResponse("416", response("Unsatisfiable range, empty body", true, false))
        }
    }

    @Bean
    fun commonErrorResponses(): OpenApiCustomizer = OpenApiCustomizer { openApi ->
        ModelConverters.getInstance().read(ApiErrorResponse::class.java).forEach { (name, schema) ->
            openApi.components.addSchemas(name, schema)
        }
        val errorSchema = Schema<Any>().`$ref`("#/components/schemas/${ApiErrorResponse::class.simpleName}")
        val errorContent = Content().addMediaType(
            org.springframework.http.MediaType.APPLICATION_JSON_VALUE,
            MediaType().schema(errorSchema)
        )

        openApi.paths.orEmpty().forEach { (path, pathItem) ->
            pathItem.readOperationsMap().forEach { (method, operation) ->
                describeAccess(path, method, operation)
                if (method == PathItem.HttpMethod.GET && (path.startsWith("/api/videos/{id}/") ||
                        path.startsWith("/api/admin/media/{id}/"))) {
                    when (path.substringAfterLast('/')) {
                        "file" -> describeMedia(operation, true)
                        "preview", "thumbnail-sheet" -> describeMedia(operation, false)
                    }
                }
                val responses = operation.responses
                responses.addApiResponse("400", ApiResponse().description("Некорректный запрос").content(errorContent))
                responses.addApiResponse("401", ApiResponse().description("Требуется авторизация").content(errorContent))
                responses.addApiResponse("403", ApiResponse().description("Недостаточно прав").content(errorContent))
                if (path.contains("{id}")) {
                    responses.addApiResponse("404", ApiResponse().description("Ресурс не найден").content(errorContent))
                }
                if (method !in setOf(PathItem.HttpMethod.GET, PathItem.HttpMethod.HEAD))
                    responses.addApiResponse("409", ApiResponse().description("Конфликт данных").content(errorContent))
                responses.addApiResponse("429", ApiResponse().description("Слишком много запросов").content(errorContent))
                responses.addApiResponse("500", ApiResponse().description("Внутренняя ошибка сервера").content(errorContent))
            }
        }
    }
}
