package com.ispf.plugin.sim.engine;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIf;

import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.TimeUnit;
import java.util.jar.JarFile;
import java.util.zip.ZipEntry;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Optional JaamSim headless probe (not §5 KPI parity, not pr-fast).
 * <p>
 * Default {@code Main-Class: com.jaamsim.ui.GUIFrame} throws
 * {@link java.awt.HeadlessException} under {@code -Djava.awt.headless=true}.
 * Non-GUI path {@code -headless -batch &lt;cfg&gt;} exits 0 on JaamSim v2026-09.
 * <p>
 * Opt-in only: {@code ISPF_JAAMSIM_PROBE=1} or {@code -Dispf.jaamsim.jar=/path}.
 * Also tagged {@code jaamsim} (excluded from default {@code test}). See
 * {@code reference/README.md}.
 */
@Tag("jaamsim")
@EnabledIf("jaamsimProbeEnabled")
class JaamSimHeadlessProbeTest {

    private static final String VERSION = "2026-09";
    private static final String JAR_NAME = "JaamSim" + VERSION + ".jar";
    private static final String DOWNLOAD =
            "https://github.com/jaamsim/jaamsim/releases/download/v" + VERSION + "/" + JAR_NAME;
    /** Pin: sha256 of JaamSim2026-09.jar from GitHub release v2026-09. */
    private static final String JAR_SHA256 =
            "fbaeffefc5b87f25fc125ed23e4b1e3422343521384580b5c9017dacfa7f8c02";
    private static final String EXAMPLE_CFG =
            "resources/examples/Basic_Objects/DowntimeEntity Example - Server.cfg";

    /** Used by {@link EnabledIf}. */
    @SuppressWarnings("unused")
    static boolean jaamsimProbeEnabled() {
        return "1".equals(System.getenv("ISPF_JAAMSIM_PROBE"))
                || (System.getProperty("ispf.jaamsim.jar") != null
                && !System.getProperty("ispf.jaamsim.jar").isBlank());
    }

    @Test
    void headlessBatchRunsAndDefaultMainThrowsHeadlessException() throws Exception {
        Path jar = resolveJar();
        Path work = Files.createTempDirectory("jaamsim-probe-");
        Path cfg = work.resolve("server.cfg");
        extractCfg(jar, EXAMPLE_CFG, cfg);
        String javaBin = currentJavaBinary();

        Proc gui = run(List.of(
                javaBin, "-Djava.awt.headless=true", "-jar", jar.toString()
        ), work, 30);
        assertThat(gui.combined)
                .as("default GUIFrame.main under -Djava.awt.headless=true must throw HeadlessException")
                .contains("java.awt.HeadlessException")
                .contains("com.jaamsim.ui.GUIFrame.main");
        assertThat(gui.exit).as("GUI main should fail in headless CI").isNotEqualTo(0);

        Proc batch = run(List.of(
                javaBin, "-Djava.awt.headless=true", "-jar", jar.toString(),
                "-headless", "-batch", cfg.getFileName().toString()
        ), work, 120);
        assertThat(batch.combined)
                .as("headless batch must not raise HeadlessException; out=%s", batch.combined)
                .doesNotContain("HeadlessException");
        assertThat(batch.exit)
                .as("JaamSim -headless -batch should exit 0; out=%s", batch.combined)
                .isEqualTo(0);

        System.out.printf(
                "JaamSim probe: jar=%s GUI_exit=%d (HeadlessException) batch_exit=%d (OK)%n",
                jar, gui.exit, batch.exit);
    }

    private static String currentJavaBinary() {
        Optional<String> cmd = ProcessHandle.current().info().command();
        return cmd.filter(s -> !s.isBlank()).orElse("java");
    }

    private static Path resolveJar() throws Exception {
        String prop = System.getProperty("ispf.jaamsim.jar");
        if (prop != null && !prop.isBlank()) {
            Path p = Path.of(prop).toAbsolutePath().normalize();
            assertThat(p).exists();
            assertSha256(p);
            return p;
        }
        Path cache = Path.of("build/tmp/jaamsim").toAbsolutePath().normalize();
        Files.createDirectories(cache);
        Path jar = cache.resolve(JAR_NAME);
        if (Files.isRegularFile(jar) && sha256(jar).equalsIgnoreCase(JAR_SHA256)) {
            return jar;
        }
        Files.deleteIfExists(jar);
        Path partial = cache.resolve(JAR_NAME + ".partial");
        Files.deleteIfExists(partial);
        System.out.printf("JaamSim probe: downloading %s → %s%n", DOWNLOAD, jar);
        HttpClient client = HttpClient.newBuilder()
                .followRedirects(HttpClient.Redirect.NORMAL)
                .connectTimeout(Duration.ofSeconds(30))
                .build();
        HttpRequest req = HttpRequest.newBuilder(URI.create(DOWNLOAD))
                .timeout(Duration.ofMinutes(2))
                .GET()
                .build();
        HttpResponse<Path> resp = client.send(req, HttpResponse.BodyHandlers.ofFile(partial));
        assertThat(resp.statusCode()).as("JaamSim download HTTP status").isEqualTo(200);
        assertSha256(partial);
        Files.move(partial, jar);
        return jar;
    }

    private static void assertSha256(Path jar) throws Exception {
        String actual = sha256(jar);
        assertThat(actual)
                .as("JaamSim jar sha256 must match pin %s", JAR_SHA256)
                .isEqualToIgnoringCase(JAR_SHA256);
    }

    private static String sha256(Path file) throws Exception {
        MessageDigest md = MessageDigest.getInstance("SHA-256");
        try (InputStream in = Files.newInputStream(file)) {
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) >= 0) {
                md.update(buf, 0, n);
            }
        }
        return HexFormat.of().formatHex(md.digest());
    }

    private static void extractCfg(Path jar, String entryName, Path dest) throws IOException {
        try (JarFile jf = new JarFile(jar.toFile())) {
            ZipEntry e = jf.getEntry(entryName);
            assertThat(e).as("example cfg %s in %s", entryName, jar).isNotNull();
            try (InputStream in = jf.getInputStream(e)) {
                Files.copy(in, dest);
            }
        }
    }

    private static Proc run(List<String> cmd, Path cwd, long timeoutSec) throws Exception {
        Path outFile = cwd.resolve("probe-out.txt");
        ProcessBuilder pb = new ProcessBuilder(new ArrayList<>(cmd));
        pb.directory(cwd.toFile());
        pb.redirectErrorStream(true);
        pb.redirectOutput(outFile.toFile());
        Process p = pb.start();
        boolean finished = p.waitFor(timeoutSec, TimeUnit.SECONDS);
        if (!finished) {
            p.destroyForcibly();
            String partial = Files.isRegularFile(outFile)
                    ? Files.readString(outFile, StandardCharsets.UTF_8)
                    : "";
            return new Proc(124, "TIMEOUT after " + timeoutSec + "s cmd=" + cmd + "\n" + partial);
        }
        String out = Files.isRegularFile(outFile)
                ? Files.readString(outFile, StandardCharsets.UTF_8)
                : "";
        return new Proc(p.exitValue(), out);
    }

    private record Proc(int exit, String combined) {
    }
}
