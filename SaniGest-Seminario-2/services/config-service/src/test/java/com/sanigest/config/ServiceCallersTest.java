package com.sanigest.config;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Pattern;

import org.junit.jupiter.api.Test;
import org.yaml.snakeyaml.Yaml;

/**
 * Reads the services' code and requires every gRPC method that one calls on another to be in the configuration of the
 * one that answers. The tests of each service use their own configuration, so without this a missing method would only
 * show up, as a denied permission, with the services running together.
 */
class ServiceCallersTest {

    private static final Path ROOT = Path.of("..", "..");
    private static final Path CLIENTS = Path.of("libraries", "grpc-communication", "src", "main", "java");

    private static final Pattern CONTRACT = Pattern.compile("import com\\.sanigest\\.contract\\.(\\w+)\\.v1\\.(\\w+)Grpc;");
    /** A public method of a client, up to the brace that closes it. */
    private static final Pattern METHOD =
        Pattern.compile("\\n    public [^;={]*?\\b(\\w+)\\([^{;]*\\{(.*?)\\n    }", Pattern.DOTALL);
    private static final Pattern RPC = Pattern.compile("\\.(\\w+)\\(request(?:, observer)?\\)");
    private static final Pattern FIELD = Pattern.compile("private final (\\w+Client) (\\w+);");

    /** What a client calls: its gRPC service, and the RPC behind each of its methods. */
    private record Client(String contract, String service, Map<String, String> rpcs) {}

    @Test
    void everyCallBetweenServicesIsAllowed() throws IOException {
        var clients = clients();
        var missing = new TreeSet<String>();
        int calls = 0;
        for (Path file : javaFiles(ROOT.resolve("services"))) {
            String caller = ROOT.resolve("services").relativize(file).getName(0).toString();
            String code = Files.readString(file);
            var field = FIELD.matcher(code);
            while (field.find()) {
                Client client = clients.get(field.group(1));
                if (client == null) {
                    continue;
                }
                var call = Pattern.compile("\\b" + field.group(2) + "\\s*(?:\\.|::)\\s*(\\w+)").matcher(code);
                while (call.find()) {
                    String calledMethod = client.rpcs().get(call.group(1));
                    if (calledMethod == null) {
                        continue;
                    }
                    calls++;
                    if (!allowed(client, "sanigest-" + caller, calledMethod)) {
                        missing.add(caller + " -> " + client.service() + "/" + calledMethod);
                    }
                }
            }
        }
        assertTrue(calls > 50, "The search found only " + calls + " calls");
        assertEquals(Set.of(), missing);
    }

    @SuppressWarnings("unchecked")
    private static boolean allowed(Client client, String caller, String calledMethod) throws IOException {
        Object value = new Yaml().load(Files.readString(configuration(client.contract())));
        for (String key : List.of("sanigest", "security", "service-auth", "callers")) {
            value = ((Map<String, Object>) value).get(key);
        }
        String service = "sanigest." + client.contract() + ".v1." + client.service() + "/";
        return ((List<Map<String, Object>>) value).stream()
            .filter(callerRule -> caller.equals(callerRule.get("client-id")))
            .flatMap(callerRule -> ((List<String>) callerRule.get("methods")).stream())
            .anyMatch(method -> method.equals(service + "*") || method.equals(service + calledMethod));
    }

    private static Path configuration(String contract) {
        return ROOT.resolve("config-data").resolve(contract + "-service.yml");
    }

    private static Map<String, Client> clients() throws IOException {
        var clients = new HashMap<String, Client>();
        for (Path file : javaFiles(ROOT.resolve(CLIENTS))) {
            String code = Files.readString(file).replace("\r\n", "\n");
            var contract = CONTRACT.matcher(code);
            if (!contract.find() || !Files.exists(configuration(contract.group(1)))) {
                continue; // The Python services declare their callers in their own code.
            }
            var rpcs = new HashMap<String, String>();
            var method = METHOD.matcher(code);
            while (method.find()) {
                var calledMethod = RPC.matcher(method.group(2));
                if (calledMethod.find()) {
                    String name = calledMethod.group(1);
                    rpcs.put(method.group(1), Character.toUpperCase(name.charAt(0)) + name.substring(1));
                }
            }
            String type = file.getFileName().toString().replace(".java", "");
            assertTrue(!rpcs.isEmpty(), type + " calls nothing");
            clients.put(type, new Client(contract.group(1), contract.group(2), rpcs));
        }
        return clients;
    }

    private static List<Path> javaFiles(Path root) throws IOException {
        try (var files = Files.walk(root)) {
            return files.filter(candidate -> candidate.toString().endsWith(".java") && candidate.toString()
                .contains("main")).toList();
        }
    }
}
