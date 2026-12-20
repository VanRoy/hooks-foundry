package com.github.vanroy.hooksfoundry.it.support;

import org.awaitility.Awaitility;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;

/**
 * The Azure emulators of compose.yaml ("azure" profile). Spring Boot's Docker Compose support does not
 * start them when other services already run (it skips startup altogether), so the Azure tests do.
 */
public final class AzureEmulators {

    private AzureEmulators() {
    }

    public static void startServiceBus() {
        up("servicebus-sql", "servicebus-emulator");
        HttpClient http = HttpClient.newHttpClient();
        // The emulator starts once SQL Server is ready, which takes a while (emulated on Apple silicon)
        Awaitility.await("Service Bus emulator").atMost(5, TimeUnit.MINUTES).pollInterval(Duration.ofSeconds(2))
                .ignoreExceptions()
                .until(() -> http.send(HttpRequest.newBuilder(URI.create("http://localhost:5300/health")).build(),
                        HttpResponse.BodyHandlers.discarding()).statusCode() == 200);
    }

    public static void startAzurite() {
        up("azurite");
        Awaitility.await("Azurite").atMost(1, TimeUnit.MINUTES).pollInterval(Duration.ofMillis(500))
                .ignoreExceptions()
                .until(() -> {
                    try (Socket socket = new Socket()) {
                        socket.connect(new InetSocketAddress("localhost", 10001), 1000);
                        return true;
                    }
                });
    }

    private static void up(String... services) {
        List<String> command = new ArrayList<>(List.of("docker", "compose", "--profile", "azure", "up", "-d"));
        command.addAll(List.of(services));
        try {
            Process process = new ProcessBuilder(command).inheritIO().start();
            if (!process.waitFor(10, TimeUnit.MINUTES) || process.exitValue() != 0) {
                throw new IllegalStateException("Could not start " + String.join(", ", services));
            }
        } catch (IOException e) {
            throw new IllegalStateException("Could not run docker compose", e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
    }
}
