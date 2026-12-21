package ru.letenkov.threadsmcp.mcp;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class BootstrapToolsTest {

    @Test
    void pingReturnsLocalDiagnosticWithoutCallingExternalApi() {
        assertEquals("pong", new BootstrapTools().ping());
    }
}
