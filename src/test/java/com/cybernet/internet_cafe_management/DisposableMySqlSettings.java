package com.cybernet.internet_cafe_management;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Properties;
import java.util.regex.Pattern;

record DisposableMySqlSettings(String prefix, String options, String user, String password) {
    private static final Pattern DATABASE_URL = Pattern.compile("(jdbc:mysql://[^/]+/)[^?]*(.*)");

    static DisposableMySqlSettings load() throws IOException {
        Properties local = new Properties();
        try (var reader = Files.newBufferedReader(Path.of("src/main/resources/application-dev.properties"))) {
            local.load(reader);
        }
        String url = setting("CYBERNET_TEST_DB_URL", local.getProperty("spring.datasource.url"));
        var match = DATABASE_URL.matcher(url);
        if (!match.matches()) {
            throw new IllegalStateException("Expected a MySQL JDBC URL for disposable test schemas");
        }
        return new DisposableMySqlSettings(match.group(1), match.group(2),
                setting("CYBERNET_TEST_DB_USER", local.getProperty("spring.datasource.username")),
                setting("CYBERNET_TEST_DB_PASSWORD", local.getProperty("spring.datasource.password")));
    }

    String serverUrl() {
        return prefix + options;
    }

    String schemaUrl(String schema) {
        if (!schema.matches("cybernet_(suite|safety)_[a-f0-9]{32}(_upgrade|_restored)?")) {
            throw new IllegalArgumentException("Expected a disposable test schema name");
        }
        return prefix + schema + options;
    }

    private static String setting(String name, String fallback) {
        String value = System.getenv(name);
        return value == null ? fallback : value;
    }
}
