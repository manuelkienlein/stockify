package de.stockify;

import java.lang.classfile.ClassFile;
import java.lang.classfile.constantpool.ClassEntry;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Check compiled dependencies, including fully qualified uses, without starting Quarkus. */
class ModuleDependenciesTest {
    private static final Pattern PROJECT_CLASS = Pattern.compile("de/stockify/([^/]+)/");
    private static final Map<String, Set<String>> ALLOWED = Map.of(
        "shared", Set.of(),
        "auth", Set.of("shared"),
        "marketdata", Set.of("auth", "shared"),
        "catalog", Set.of("auth", "shared", "marketdata"),
        "exchange", Set.of("auth", "shared", "marketdata"),
        "watchlist", Set.of("auth", "shared", "marketdata"),
        "fundamentals", Set.of("auth", "shared", "marketdata"),
        "ledger", Set.of("auth", "shared", "marketdata"),
        "portfolio", Set.of("auth", "shared", "catalog", "ledger"),
        "synchronization", Set.of("auth", "shared", "marketdata", "catalog", "fundamentals", "exchange")
    );

    @Test
    void dependenciesFollowModuleBoundaries() throws Exception {
        Path root = Path.of("target/classes/de/stockify");
        var violations = new ArrayList<String>();
        try (var files = Files.walk(root)) {
            var classes = files.filter(p -> p.toString().endsWith(".class")).toList();
            assertFalse(classes.isEmpty());
            for (Path file : classes) {
                String module = root.relativize(file).getName(0).toString();
                assertTrue(ALLOWED.containsKey(module), () -> "Undeclared module " + module);
                for (var entry : ClassFile.of().parse(file).constantPool()) {
                    if (!(entry instanceof ClassEntry dependency)) continue;
                    String name = dependency.asInternalName();
                    var match = PROJECT_CLASS.matcher(name);
                    if (match.find() && !module.equals(match.group(1)) && !ALLOWED.get(module).contains(match.group(1))) {
                        violations.add(file.getFileName() + " -> " + name);
                    }
                    if (file.getFileName().toString().endsWith("Resource.class")
                            && (name.startsWith("java/sql/") || name.startsWith("javax/sql/"))) {
                        violations.add("JDBC in REST resource " + file.getFileName());
                    }
                }
            }
        }
        assertTrue(violations.isEmpty(), () -> String.join("\n", violations));
    }
}
