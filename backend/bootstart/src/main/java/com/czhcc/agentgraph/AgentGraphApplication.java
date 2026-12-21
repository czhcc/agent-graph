package com.czhcc.agentgraph;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.system.ApplicationHome;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;

@SpringBootApplication
public class AgentGraphApplication {
    public static void main(String[] args) {
        var application = new SpringApplication(AgentGraphApplication.class);
        var home = new ApplicationHome(AgentGraphApplication.class).getDir().toPath();
        application.setDefaultProperties(Map.of("agent-graph.project-dir", projectDirectory(home).toString()));
        application.run(args);
    }

    // Classes and the packaged JAR can run from different working directories.
    static Path projectDirectory(Path home) {
        for (Path dir = home.toAbsolutePath(); dir != null; dir = dir.getParent()) {
            if (Files.isRegularFile(dir.resolve("backend/bootstart/pom.xml"))) return dir;
        }
        // Standalone deployment outside the source tree.
        return Path.of("").toAbsolutePath();
    }
}
