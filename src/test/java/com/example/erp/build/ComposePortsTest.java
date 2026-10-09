package com.example.erp.build;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import org.junit.Test;
import org.yaml.snakeyaml.Yaml;

/**
 * No compose service publishes a port on anything but the host loopback interface, and no
 * service shares the host network. Checks both the source {@code docker-compose.yml} and
 * the rendered configuration that {@code make test} writes with {@code docker compose config}.
 */
public class ComposePortsTest {

    static final String LOOPBACK = "127.0.0.1";

    /** Services and port entries that would listen on a non-loopback host interface. */
    @SuppressWarnings("unchecked")
    static List<String> violations(Object composeDocument) {
        List<String> found = new ArrayList<>();
        if (!(composeDocument instanceof Map)) {
            found.add("not a compose document");
            return found;
        }
        Object services = ((Map<String, Object>) composeDocument).get("services");
        if (!(services instanceof Map)) {
            return found;
        }
        for (Map.Entry<String, Object> s : ((Map<String, Object>) services).entrySet()) {
            Map<String, Object> service = s.getValue() instanceof Map
                    ? (Map<String, Object>) s.getValue() : new java.util.HashMap<String, Object>();
            if ("host".equals(String.valueOf(service.get("network_mode")))) {
                found.add(s.getKey() + ": network_mode host");
            }
            Object ports = service.get("ports");
            if (ports == null) {
                continue;
            }
            if (!(ports instanceof List)) {
                found.add(s.getKey() + ": unreadable ports " + ports);
                continue;
            }
            for (Object port : (List<Object>) ports) {
                if (!loopbackOnly(port)) {
                    found.add(s.getKey() + ": " + port);
                }
            }
        }
        return found;
    }

    @SuppressWarnings("unchecked")
    private static boolean loopbackOnly(Object port) {
        if (port instanceof Map) {
            return LOOPBACK.equals(String.valueOf(((Map<String, Object>) port).get("host_ip")));
        }
        String[] parts = String.valueOf(port).split(":");
        return parts.length == 3 && LOOPBACK.equals(parts[0]);
    }

    private static Object yaml(String text) {
        return new Yaml().load(text);
    }

    @Test
    public void loopbackShortFormIsAccepted() {
        assertEquals(new ArrayList<String>(),
                violations(yaml("services:\n  web:\n    ports:\n      - \"127.0.0.1:20300:8080\"\n")));
    }

    @Test
    public void allInterfaceShortFormsAreRejected() {
        assertEquals(1, violations(yaml("services:\n  web:\n    ports:\n      - \"20300:8080\"\n")).size());
        assertEquals(1, violations(yaml("services:\n  web:\n    ports:\n      - \"8080\"\n")).size());
        assertEquals(1, violations(yaml("services:\n  web:\n    ports:\n      - 8080\n")).size());
        assertEquals(1, violations(yaml("services:\n  web:\n    ports:\n      - \"0.0.0.0:20300:8080\"\n")).size());
    }

    @Test
    public void renderedLongFormNeedsLoopbackHostIp() {
        String ok = "services:\n  web:\n    ports:\n      - mode: ingress\n        host_ip: 127.0.0.1\n"
                + "        target: 8080\n        published: \"20300\"\n        protocol: tcp\n";
        String open = "services:\n  web:\n    ports:\n      - mode: ingress\n"
                + "        target: 8080\n        published: \"20300\"\n        protocol: tcp\n";
        assertEquals(new ArrayList<String>(), violations(yaml(ok)));
        assertEquals(1, violations(yaml(open)).size());
    }

    @Test
    public void hostNetworkIsRejected() {
        assertEquals(1, violations(yaml("services:\n  web:\n    network_mode: host\n")).size());
    }

    @Test
    public void serviceWithoutPortsIsAccepted() {
        assertEquals(new ArrayList<String>(), violations(yaml("services:\n  db:\n    expose:\n      - \"9092\"\n")));
    }

    private static Object load(File f) throws IOException {
        assertTrue(f.getPath() + " is missing; run `make test`, which renders it with docker compose config",
                f.isFile());
        try (InputStream in = Files.newInputStream(f.toPath())) {
            return new Yaml().load(in);
        }
    }

    @Test
    public void sourceComposeFilePublishesOnlyOnLoopback() throws IOException {
        File root = new File(System.getProperty("basedir", "."));
        Object doc = load(new File(root, "docker-compose.yml"));
        assertEquals(new ArrayList<String>(), violations(doc));
    }

    @Test
    public void renderedComposeConfigPublishesOnlyOnLoopback() throws IOException {
        File root = new File(System.getProperty("basedir", "."));
        Object doc = load(new File(root, "target/compose.rendered.yml"));
        assertTrue("rendered config has no services", ((Map<?, ?>) doc).get("services") instanceof Map);
        assertEquals(new ArrayList<String>(), violations(doc));
    }
}
