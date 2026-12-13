package de.stockify;

import com.fasterxml.jackson.databind.JavaType;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import de.stockify.auth.PublicSessionEndpoint;
import de.stockify.auth.SyncAuthentication;
import de.stockify.auth.TokenAccess;
import de.stockify.shared.ApiProblemMapper;
import jakarta.ws.rs.Consumes;
import jakarta.ws.rs.CookieParam;
import jakarta.ws.rs.DefaultValue;
import jakarta.ws.rs.HeaderParam;
import jakarta.ws.rs.HttpMethod;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.PathParam;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.QueryParam;
import jakarta.ws.rs.core.Context;
import jakarta.ws.rs.core.Response;
import java.io.InputStream;
import java.lang.reflect.Method;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.jboss.resteasy.reactive.RestResponse;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** The published document is static. Verify the compiled API independently of OpenAPI scanning. */
class ApiContractTest {
    private final ObjectMapper json = new ObjectMapper();
    private JsonNode contract;

    @Test
    void resourcesAndContractAgreeInBothDirections() throws Exception {
        try (var stream = getClass().getResourceAsStream("/META-INF/openapi.json")) {
            contract = json.readTree(stream);
        }
        var expected = new HashSet<String>();
        var ids = new HashSet<String>();
        contract.path("paths").properties().forEach(path -> {
            assertTrue(path.getKey().startsWith("/api/v1/"));
            path.getValue().properties().forEach(op -> {
                expected.add(op.getKey() + " " + path.getKey());
                var id = op.getValue().path("operationId").asText();
                assertTrue(!id.isBlank() && ids.add(id), "Missing or duplicate operationId " + id);
            });
        });

        var root = java.nio.file.Path.of("target/classes");
        try (var files = Files.walk(root.resolve("de/stockify"))) {
            for (var file : files.filter(p -> p.toString().endsWith(".class")).toList()) {
                String name = root.relativize(file).toString().replace(java.io.File.separatorChar, '.');
                Class<?> resource = Class.forName(name.substring(0, name.length() - 6), false, getClass().getClassLoader());
                if (!resource.isAnnotationPresent(Path.class)) continue;
                for (Method method : resource.getDeclaredMethods()) {
                    for (var annotation : method.getAnnotations()) {
                        HttpMethod verb = annotation.annotationType().getAnnotation(HttpMethod.class);
                        if (verb == null) continue;
                        String http = verb.value().toLowerCase(Locale.ROOT);
                        var suffix = method.getAnnotation(Path.class);
                        String path = resource.getAnnotation(Path.class).value();
                        if (suffix != null) path += "/" + suffix.value().replaceFirst("^/", "").replaceAll(":[^}]+}", "}");
                        String route = http + " " + path;
                        assertTrue(expected.remove(route), "Duplicate or undocumented route " + route);
                        checkOperation(method, contract.path("paths").path(path).path(http));
                    }
                }
            }
        }
        assertTrue(expected.isEmpty(), "Unimplemented routes " + expected);
        checkType(json.constructType(ApiProblemMapper.ProblemDetail.class),
                contract.at("/components/schemas/ProblemDetail"), "ProblemDetail");
    }

    private void checkOperation(Method method, JsonNode operation) {
        String id = operation.path("operationId").asText();
        Class<?> resource = method.getDeclaringClass();
        assertEquals(method.isAnnotationPresent(Deprecated.class), operation.path("deprecated").asBoolean(), id);
        JsonNode security = operation.required("security");
        assertEquals(method.isAnnotationPresent(PublicSessionEndpoint.class), security.isEmpty(), id);
        assertEquals(resource.isAnnotationPresent(SyncAuthentication.class), security.findValue("marketSyncBearer") != null, id);
        TokenAccess access = method.getAnnotation(TokenAccess.class);
        if (access == null) access = resource.getAnnotation(TokenAccess.class);
        assertEquals(access != null, security.findValue("accessToken") != null, id);
        var scopes = operation.path("x-token-scopes").valueStream().map(JsonNode::asText).collect(Collectors.toSet());
        assertEquals(access != null, !scopes.isEmpty(), id);
        if (access != null) {
            assertEquals(access.value() == TokenAccess.Area.USERS || access.value() == TokenAccess.Area.IDENTITY,
                    scopes.contains("USER_ADMIN"), id);
            if (access.value() == TokenAccess.Area.USERS) assertEquals(Set.of("USER_ADMIN"), scopes, id);
        }

        var names = new HashSet<String>();
        for (var param : operation.path("parameters")) {
            if (param.has("$ref")) continue; // Shared request header enforced by ApiAccess.
            names.add(param.path("in").asText() + ":" + param.path("name").asText());
        }
        boolean body = false;
        for (var param : method.getParameters()) {
            var path = param.getAnnotation(PathParam.class);
            var query = param.getAnnotation(QueryParam.class);
            if (path != null || query != null) {
                String key = path == null ? "query:" + query.value() : "path:" + path.value();
                assertTrue(names.remove(key), id + " " + key);
                var value = param.getAnnotation(DefaultValue.class);
                for (var item : operation.path("parameters")) {
                    if (!key.equals(item.path("in").asText() + ":" + item.path("name").asText())) continue;
                    if (path != null) assertTrue(item.path("required").asBoolean(), key);
                    assertEquals(value == null ? null : value.value(), item.at("/schema/default").asText(null), id + " " + key);
                    checkType(json.constructType(param.getParameterizedType()), item.required("schema"), id + " " + key);
                }
            } else if (!param.isAnnotationPresent(Context.class) && !param.isAnnotationPresent(CookieParam.class)
                    && !param.isAnnotationPresent(HeaderParam.class)) {
                assertFalse(body, id);
                body = true;
                var consumes = method.isAnnotationPresent(Consumes.class)
                        ? method.getAnnotation(Consumes.class) : resource.getAnnotation(Consumes.class);
                checkContent(operation.path("requestBody"), consumes.value(), json.constructType(param.getParameterizedType()), id);
            }
        }
        assertEquals(body, operation.has("requestBody"), id);
        assertTrue(names.isEmpty(), id + " " + names);
        var result = json.constructType(method.getGenericReturnType());
        if (result.hasRawClass(RestResponse.class)) result = result.containedType(0);
        if (result.hasRawClass(void.class) || result.hasRawClass(Void.class)) {
            assertFalse(operation.required("responses").required("204").has("content"), id);
            return;
        }
        var produces = method.isAnnotationPresent(Produces.class)
                ? method.getAnnotation(Produces.class) : resource.getAnnotation(Produces.class);
        var success = operation.path("responses").properties().stream()
                .filter(entry -> entry.getKey().matches("20[012]")).findFirst().orElseThrow().getValue();
        checkContent(success, produces.value(), result, id);
    }

    private void checkContent(JsonNode message, String[] mediaTypes, JavaType type, String id) {
        JsonNode content = message.required("content");
        assertEquals(Set.of(mediaTypes), content.propertyStream().map(java.util.Map.Entry::getKey).collect(Collectors.toSet()), id);
        for (var media : content) checkType(type, media.required("schema"), id);
    }

    private void checkType(JavaType type, JsonNode schema, String field) {
        if (schema.has("anyOf")) schema = schema.get("anyOf").get(0);
        boolean referenced = schema.has("$ref");
        if (referenced) schema = contract.at(schema.get("$ref").asText().substring(1));
        JsonNode kind = schema.required("type");
        String actual = kind.isArray() ? kind.get(0).asText() : kind.asText();
        Class<?> raw = type.getRawClass();
        if (type.isCollectionLikeType()) {
            assertEquals("array", actual, field);
            checkType(type.getContentType(), schema.required("items"), field + "[]");
        } else if (type.isMapLikeType()) {
            assertEquals("object", actual, field);
            checkType(type.getContentType(), schema.required("additionalProperties"), field);
        } else if (raw.isRecord()) {
            assertEquals("object", actual, field);
            var properties = json.getSerializationConfig().introspect(type).findProperties();
            var fields = schema.required("properties");
            assertEquals(properties.size(), fields.size(), field);
            for (var prop : properties) {
                checkType(prop.getPrimaryType(), fields.required(prop.getName()), field + "." + prop.getName());
            }
        } else if (raw.isEnum()) {
            var values = Arrays.stream(raw.getEnumConstants()).map(Object::toString).toList();
            var documented = schema.required("enum").valueStream().map(JsonNode::asText).toList();
            assertTrue(values.containsAll(documented), field);
            // An inline schema may narrow the enum for a specific input, e.g. import sources.
            if (referenced) assertEquals(Set.copyOf(values), Set.copyOf(documented), field);
        } else if (raw == Response.class || raw == InputStream.class) {
            assertEquals("binary", schema.path("format").asText(), field);
        } else if (raw == int.class || raw == long.class || raw == Long.class || raw == Integer.class) {
            assertEquals("integer", actual, field);
        } else if (raw == boolean.class || raw == Boolean.class) {
            assertEquals("boolean", actual, field);
        } else if (raw == BigDecimal.class) {
            // Split ratios are integer inputs; monetary values use decimal strings.
            if (!actual.equals("integer")) assertEquals("decimal", schema.path("format").asText(), field);
        } else {
            assertEquals("string", actual, field);
            if (raw == UUID.class) assertEquals("uuid", schema.path("format").asText(), field);
            if (raw == LocalDate.class) assertEquals("date", schema.path("format").asText(), field);
            if (raw == Instant.class || raw == OffsetDateTime.class) assertEquals("date-time", schema.path("format").asText(), field);
        }
    }
}
