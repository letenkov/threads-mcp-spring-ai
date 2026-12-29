package ru.letenkov.threadsmcp;

import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.core.importer.ImportOption;
import org.junit.jupiter.api.Test;

import ru.letenkov.threadsmcp.token.AppAccessToken;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;
import static com.tngtech.archunit.library.Architectures.layeredArchitecture;

class ArchitectureTest {
    private static final String ROOT = "ru.letenkov.threadsmcp";

    @Test
    void restrictDependenciesBetweenServerPackages() {
        var production = new ClassFileImporter()
                .withImportOption(ImportOption.Predefined.DO_NOT_INCLUDE_TESTS)
                .importPackages(ROOT);

        noClasses()
                .that()
                .doNotHaveFullyQualifiedName(ROOT + ".client.TrendingHttpExchange")
                .should()
                .callMethod(AppAccessToken.class, "authorizationHeader")
                .check(production);

        // ADR 007. The application entry point wires the packages together.
        layeredArchitecture()
                .consideringOnlyDependenciesInLayers()
                .layer("MCP")
                .definedBy(ROOT + ".mcp..")
                .layer("Service")
                .definedBy(ROOT + ".service..")
                .layer("Client")
                .definedBy(ROOT + ".client..")
                .layer("Config")
                .definedBy(ROOT + ".config..")
                .layer("Token")
                .definedBy(ROOT + ".token..")
                .whereLayer("MCP")
                .mayOnlyAccessLayers("Service", "Client", "Token")
                .whereLayer("Service")
                .mayOnlyAccessLayers("Client", "Config", "Token")
                .whereLayer("Client")
                .mayOnlyAccessLayers("Config", "Token")
                .whereLayer("Config")
                .mayOnlyAccessLayers("Token")
                .whereLayer("Token")
                .mayOnlyAccessLayers("Client", "Config")
                .check(production);
    }
}
