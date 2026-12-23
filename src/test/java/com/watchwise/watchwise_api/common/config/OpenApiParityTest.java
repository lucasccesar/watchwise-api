package com.watchwise.watchwise_api.common.config;

import com.watchwise_test.WatchwiseIntegrationTestApplication;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.yaml.snakeyaml.LoaderOptions;
import org.yaml.snakeyaml.Yaml;
import org.yaml.snakeyaml.constructor.SafeConstructor;

import java.io.IOException;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Collection;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(classes = WatchwiseIntegrationTestApplication.class,
        properties = {"app.auth.test-user-provisioning.enabled=true",
                "app.auth.admin-bootstrap.token=parity-test-fixture-not-a-real-bootstrap-token"})
@Testcontainers
class OpenApiParityTest {
    private static final Path SPECIFICATION = Path.of("docs/context/openapi.yaml");
    private static final Set<String> METHODS = Set.of("get", "post", "put", "patch", "delete", "head", "options", "trace");

    @Container
    static final PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:16-alpine");

    @DynamicPropertySource
    static void configureDatabase(DynamicPropertyRegistry properties) {
        properties.add("spring.datasource.url", postgres::getJdbcUrl);
        properties.add("spring.datasource.username", postgres::getUsername);
        properties.add("spring.datasource.password", postgres::getPassword);
        properties.add("spring.docker.compose.enabled", () -> "false");
    }

    @Autowired
    @Qualifier("requestMappingHandlerMapping")
    private RequestMappingHandlerMapping mappings;

    @Value("${server.servlet.context-path}")
    private String apiPrefix;

    @Test
    void shouldDocumentEverySpringOperationAndOnlyMappedOperations() throws IOException {
        Map<?, ?> spec = readSpec(true);
        @SuppressWarnings("unchecked")
        var servers = (Collection<Map<String, Object>>) spec.get("servers");
        assertThat(servers).extracting(server -> URI.create((String) server.get("url")).getPath())
                .contains(apiPrefix);

        Set<String> documented = new TreeSet<>();
        ((Map<?, ?>) spec.get("paths")).forEach((path, definition) -> {
            if (definition instanceof Map<?, ?> operations) {
                operations.keySet().stream().map(Object::toString).filter(METHODS::contains)
                        .forEach(method -> documented.add(operation(method, path.toString())));
            }
        });
        Set<String> implemented = new TreeSet<>();
        mappings.getHandlerMethods().forEach((mapping, handler) -> {
            if (!handler.getBeanType().getPackageName().startsWith("com.watchwise.watchwise_api")) {
                return;
            }
            assertThat(mapping.getMethodsCondition().getMethods())
                    .as("Explicit HTTP methods for %s", mapping.getPatternValues()).isNotEmpty();
            mapping.getMethodsCondition().getMethods().forEach(method -> mapping.getPatternValues()
                    .forEach(path -> implemented.add(operation(method.name(), path))));
        });

        Set<String> missing = new TreeSet<>(implemented);
        missing.removeAll(documented);
        Set<String> stale = new TreeSet<>(documented);
        stale.removeAll(implemented);
        assertThat(missing).as("Spring routes missing from OpenAPI. Spec-only routes: %s", stale).isEmpty();
        assertThat(stale).as("OpenAPI routes without a Spring handler").isEmpty();
    }

    @Test
    void shouldResolveAllLocalSchemaReferencesInStrictYaml() throws IOException {
        Map<?, ?> spec = readSpec(false);
        assertThat(spec.get("openapi")).isEqualTo("3.0.3");
        Set<String> invalid = new TreeSet<>();
        checkReferences(spec, spec, invalid);
        assertThat(invalid).as("Unresolved OpenAPI references").isEmpty();
    }

    private Map<?, ?> readSpec(boolean allowDuplicateKeys) throws IOException {
        LoaderOptions options = new LoaderOptions();
        options.setAllowDuplicateKeys(allowDuplicateKeys);
        try (var reader = Files.newBufferedReader(SPECIFICATION)) {
            return new Yaml(new SafeConstructor(options)).load(reader);
        }
    }

    private String operation(String method, String path) {
        return method.toUpperCase(Locale.ROOT) + " " + apiPrefix + path.replaceAll("\\{[^}]+}", "{}");
    }

    private void checkReferences(Object node, Map<?, ?> root, Set<String> invalid) {
        if (node instanceof Map<?, ?> fields) {
            if (fields.get("$ref") instanceof String reference && reference.startsWith("#/")) {
                Object resolved = root;
                for (String token : reference.substring(2).split("/")) {
                    resolved = resolved instanceof Map<?, ?> current
                            ? current.get(token.replace("~1", "/").replace("~0", "~")) : null;
                }
                if (resolved == null) {
                    invalid.add(reference);
                }
            }
            fields.values().forEach(value -> checkReferences(value, root, invalid));
        } else if (node instanceof Collection<?> values) {
            values.forEach(value -> checkReferences(value, root, invalid));
        }
    }
}
