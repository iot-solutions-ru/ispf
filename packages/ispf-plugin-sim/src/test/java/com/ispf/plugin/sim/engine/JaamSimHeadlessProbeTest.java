package com.ispf.plugin.sim.engine;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.jar.JarFile;
import java.util.zip.ZipEntry;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Test-only JaamSim headless probe (not §5 KPI parity).
 * <p>
 * JaamSim ships as a ~19 MB fat JAR from GitHub releases (not Maven Central / PyPI).
 * Default {@code Main-Class: com.jaamsim.ui.GUIFrame} calls {@code Toolkit.getScreenSize()}
 * and throws {@link java.awt.HeadlessException} under {@code -Djava.awt.headless=true}.
 * The supported non-GUI path is {@code -headless -batch <cfg>}, which this probe exercises.
 * <p>
 * DesCrossCheckTest does <strong>not</strong> claim JaamSim KPI parity: no stable JSON KPI
 * contract for the five §5 models, and the jar is too large to treat as a default pr-fast
 * dependency. Pin: JaamSim v2026-09.
 * <p>
 * Tagged {@code jaamsim} — excluded from default {@code test} / pr-fast (19 MB download).
 * Run with {@code -PincludeTags=jaamsim}. Concrete GUI failure is also documented in
 * {@code reference/README.md}.
 */
@Tag("jaamsim")
class JaamSimHeadlessProbeTest {

    private static final String VERSION = "2026-09";
    private static final String JAR_NAME = "JaamSim" + VERSION + ".jar";
    private static final String DOWNLOAD =
            "https://github.com/jaamsim/jaamsim/releases/download/v" + VERSION + "/" + JAR_NAME;
    private static final String EXAMPLE_CFG =
            "resources/examples/Basic_Objects/DowntimeEntity Example - Server.cfg";

    @Test
    void headlessBatchRunsAndDefaultMainThrowsHeadlessException() throws Exception {
        Path jar = resolveJar();
        Path work = Files.createTempDirectory("jaamsim-probe-");
        Path cfg = work.resolve("server.cfg");
        extractCfg(jar, EXAMPLE_CFG, cfg);

        // 1) Default GUI main under AWT headless → concrete HeadlessException (not "no PyPI").
        Proc gui = run(List.of(
                "java", "-Djava.awt.headless=true", "-jar", jar.toString()
        ), work, 30);
        assertThat(gui.combined)
                .as("default GUIFrame.main under -Djava.awt.headless=true must throw HeadlessException")
                .contains("java.awt.HeadlessException")
                .contains("com.jaamsim.ui.GUIFrame.main");
        assertThat(gui.exit).as("GUI main should fail in headless CI").isNotEqualTo(0);

        // 2) Documented non-GUI path: -headless -batch <cfg> exits 0.
        Proc batch = run(List.of(
                "java", "-Djava.awt.headless=true", "-jar", jar.toString(),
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

    private static Path resolveJar() throws IOException, InterruptedException {
        String prop = System.getProperty("ispf.jaamsim.jar");
        if (prop != null && !prop.isBlank()) {
            Path p = Path.of(prop);
            assertThat(p).exists();
            return p.toAbsolutePath().normalize();
        }
        Path cache = Path.of("build/tmp/jaamsim").toAbsolutePath().normalize();
        Files.createDirectories(cache);
        Path jar = cache.resolve(JAR_NAME);
        if (Files.isRegularFile(jar) && Files.size(jar) > 1_000_000) {
            return jar;
        }
        System.out.printf("JaamSim probe: downloading %s → %s%n", DOWNLOAD, jar);
        try (InputStream in = URI.create(DOWNLOAD).toURL().openStream()) {
            Files.copy(in, jar, StandardCopyOption.REPLACE_EXISTING);
        }
        assertThat(Files.size(jar)).as("downloaded JaamSim jar").isGreaterThan(1_000_000L);
        return jar;
    }

    private static void extractCfg(Path jar, String entryName, Path dest) throws IOException {
        try (JarFile jf = new JarFile(jar.toFile())) {
            ZipEntry e = jf.getEntry(entryName);
            assertThat(e).as("example cfg %s in %s", entryName, jar).isNotNull();
            try (InputStream in = jf.getInputStream(e)) {
                Files.copy(in, dest, StandardCopyOption.REPLACE_EXISTING);
            }
        }
    }

    private static Proc run(List<String> cmd, Path cwd, long timeoutSec) throws Exception {
        ProcessBuilder pb = new ProcessBuilder(cmd);
        pb.directory(cwd.toFile());
        pb.redirectErrorStream(true);
        Process p = pb.start();
        boolean finished = p.waitFor(timeoutSec, TimeUnit.SECONDS);
        if (!finished) {
            p.destroyForcibly();
            return new Proc(124, "TIMEOUT after " + timeoutSec + "s cmd=" + cmd);
        }
        String out = new String(p.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        return new Proc(p.exitValue(), out);
    }

    private record Proc(int exit, String combined) {
    }
}
