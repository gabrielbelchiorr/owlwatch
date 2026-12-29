package dev.owlwatch.support;

import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.postgresql.PostgreSQLContainer;

public abstract class DatabaseTestSupport {
    private static final PostgreSQLContainer DATABASE;
    private static final String EXTERNAL = System.getenv("OP_TEST_DB_URL");

    static {
        if (EXTERNAL == null || EXTERNAL.isBlank()) {
            DATABASE =
                    new PostgreSQLContainer("postgres:17.11-alpine")
                            .withDatabaseName("owlwatch_test")
                            .withUsername("owlwatch")
                            .withPassword("test-only-password");
            DATABASE.start();
        } else {
            if (!EXTERNAL.matches("jdbc:postgresql://[^/]+/owlwatch_test(?:\\?.*)?")) {
                throw new IllegalArgumentException(
                        "Banco externo de testes deve se chamar owlwatch_test.");
            }
            DATABASE = null;
        }
    }

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        registry.add(
                "spring.datasource.url", () -> DATABASE != null ? DATABASE.getJdbcUrl() : EXTERNAL);
        registry.add(
                "spring.datasource.username",
                () ->
                        DATABASE != null
                                ? DATABASE.getUsername()
                                : System.getenv("OP_TEST_DB_USERNAME"));
        registry.add(
                "spring.datasource.password",
                () ->
                        DATABASE != null
                                ? DATABASE.getPassword()
                                : System.getenv("OP_TEST_DB_PASSWORD"));
        registry.add("owlwatch.registration-enabled", () -> true);
        registry.add("owlwatch.engine-enabled", () -> false);
        // Nenhum teste pode enviar mensagens a provedores reais.
        registry.add("owlwatch.channels-enabled", () -> false);
        registry.add("server.servlet.session.cookie.secure", () -> false);
    }
}
