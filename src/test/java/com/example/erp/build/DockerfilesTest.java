package com.example.erp.build;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.junit.Test;

/**
 * Every Dockerfile in the repository fetches over HTTPS only, never disables signature or
 * certificate checks, and verifies each file it downloads with a checksum.
 */
public class DockerfilesTest {

    private static final String[] BYPASSES = {
        "http://", "--allow-unauthenticated", "--force-yes", "trusted=yes", "allowunauthenticated",
        "--no-check-gpg", "--no-check-certificate", "--insecure", "curl -k ", "allowinsecurerepositories",
    };

    private static final Pattern ADD_URL = Pattern.compile("(?im)^\\s*ADD\\s+(\\S+://\\S+)\\s+(\\S+)\\s*$");

    /** Problems found in one Dockerfile's text. */
    static List<String> problems(String dockerfile) {
        List<String> problems = new ArrayList<>();
        String lower = dockerfile.toLowerCase(Locale.ROOT);
        for (String bypass : BYPASSES) {
            if (lower.contains(bypass)) {
                problems.add("uses " + bypass.trim());
            }
        }
        Matcher m = ADD_URL.matcher(dockerfile);
        while (m.find()) {
            String url = m.group(1);
            String dest = m.group(2);
            if (!url.startsWith("https://")) {
                problems.add("downloads over a non-HTTPS URL: " + url);
            }
            Pattern check = Pattern.compile("[0-9a-f]{40,128}\\s+" + Pattern.quote(dest)
                    + "[\"']?\\s*\\|\\s*sha(1|256|512)sum\\s+-c");
            if (!check.matcher(dockerfile).find()) {
                problems.add("does not verify a checksum of " + dest);
            }
        }
        return problems;
    }

    private static List<File> dockerfiles(File dir) {
        List<File> found = new ArrayList<>();
        File[] children = dir.listFiles();
        if (children == null) {
            return found;
        }
        for (File f : children) {
            if (f.isDirectory()) {
                if (!f.getName().equals("target") && !f.getName().startsWith(".")) {
                    found.addAll(dockerfiles(f));
                }
            } else if (f.getName().equals("Dockerfile") || f.getName().startsWith("Dockerfile.")
                    || f.getName().toLowerCase(Locale.ROOT).endsWith(".dockerfile")) {
                found.add(f);
            }
        }
        return found;
    }

    @Test
    public void verifiedHttpsDownloadPasses() {
        String df = "FROM openjdk:8u131-jre\n"
                + "ADD https://example.org/tool.jar /opt/tool.jar\n"
                + "RUN echo \"" + hex(64) + "  /opt/tool.jar\" | sha256sum -c -\n";
        assertEquals(new ArrayList<String>(), problems(df));
    }

    @Test
    public void unverifiedDownloadIsReported() {
        List<String> p = problems("FROM x\nADD https://example.org/tool.jar /opt/tool.jar\n");
        assertEquals(1, p.size());
        assertTrue(p.get(0), p.get(0).contains("/opt/tool.jar"));
    }

    @Test
    public void checksumOfAnotherFileDoesNotCount() {
        String df = "FROM x\n"
                + "ADD https://example.org/a.tgz /tmp/a.tgz\n"
                + "ADD https://example.org/b.jar /opt/b.jar\n"
                + "RUN echo \"" + hex(40) + "  /tmp/a.tgz\" | sha1sum -c -\n";
        List<String> p = problems(df);
        assertEquals(p.toString(), 1, p.size());
        assertTrue(p.get(0), p.get(0).contains("/opt/b.jar"));
    }

    @Test
    public void plainHttpAndAptBypassesAreReported() {
        assertFalse(problems("FROM x\nADD http://example.org/a.jar /a.jar\n").isEmpty());
        assertFalse(problems("FROM x\nRUN apt-get install -y --allow-unauthenticated foo\n").isEmpty());
        assertFalse(problems("FROM x\nRUN apt-get install -y --force-yes foo\n").isEmpty());
        assertFalse(problems("FROM x\nRUN echo 'deb [trusted=yes] https://a b c' > /etc/apt/s.list\n").isEmpty());
        assertFalse(problems("FROM x\nRUN echo 'APT::Get::AllowUnauthenticated \"true\";' > /e\n").isEmpty());
        assertFalse(problems("FROM x\nRUN wget --no-check-certificate https://a/b\n").isEmpty());
    }

    @Test
    public void repositoryDockerfilesFetchOnlyVerifiedHttpsFiles() throws IOException {
        File root = new File(System.getProperty("basedir", "."));
        List<File> files = dockerfiles(root);
        assertTrue("no Dockerfiles found under " + root.getAbsolutePath(), files.size() >= 2);
        for (File f : files) {
            String text = new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8);
            assertEquals(f.getPath(), new ArrayList<String>(), problems(text));
        }
    }

    private static String hex(int length) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < length; i++) {
            sb.append("0123456789abcdef".charAt(i % 16));
        }
        return sb.toString();
    }
}
