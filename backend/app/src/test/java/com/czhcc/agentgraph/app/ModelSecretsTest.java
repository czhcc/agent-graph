package com.czhcc.agentgraph.app;

import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import static org.junit.jupiter.api.Assertions.*;

class ModelSecretsTest {
    @Test
    void savedCredentialsSurviveRestartAndAreBoundToTheirProfileAndService(@TempDir Path home) throws Exception {
        var file = home.resolve("models.key");
        var secrets = new ModelSecrets("", file.toString());
        var row = new ModelProfile();
        row.baseUrl = "http://localhost:8081/v1";
        row.encryptedKey = secrets.encrypt(row, "test-credential");
        assertFalse(row.encryptedKey.contains("test-credential"));
        assertNotEquals(row.encryptedKey, secrets.encrypt(row, "test-credential"));
        var restarted = new ModelSecrets("", file.toString());
        assertEquals("test-credential", restarted.decrypt(row));

        var other = new ModelProfile();
        other.baseUrl = row.baseUrl;
        other.encryptedKey = row.encryptedKey;
        assertThrows(IllegalArgumentException.class, () -> restarted.decrypt(other));
        row.baseUrl = "http://localhost:8082/v1";
        assertThrows(IllegalArgumentException.class, () -> restarted.decrypt(row));
        Files.delete(file);
        assertThrows(IllegalArgumentException.class, () -> new ModelSecrets("", file.toString()).decrypt(row));
        assertFalse(Files.exists(file));
    }
}
