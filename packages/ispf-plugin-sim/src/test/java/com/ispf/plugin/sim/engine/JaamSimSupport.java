package com.ispf.plugin.sim.engine;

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
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;

import static org.assertj.core.api.Assertions.assertThat;

/** Shared JaamSim jar resolve / headless batch helpers (test-only, opt-in). */
final class JaamSimSupport {

    static final String VERSION = "2026-09";
    static final String JAR_NAME = "JaamSim" + VERSION + ".jar";
    static final String DOWNLOAD =
            "https://github.com/jaamsim/jaamsim/releases/download/v" + VERSION + "/" + JAR_NAME;
    /** Pin: sha256 of JaamSim2026-09.jar from GitHub release v2026-09. */
    static final String JAR_SHA256 =
            "fbaeffefc5b87f25fc125ed23e4b1e3422343521384580b5c9017dacfa7f8c02";

    private static final Pattern SAMPLE_AVG = Pattern.compile(
            "Stats\\tSampleAverage\\t(\\S+)\\t(\\S+)");

    private JaamSimSupport() {
    }

    static boolean probeEnabled() {
        return "1".equals(System.getenv("ISPF_JAAMSIM_PROBE"))
                || "1".equals(System.getenv("ISPF_JAAMSIM_DES"))
                || (System.getProperty("ispf.jaamsim.jar") != null
                && !System.getProperty("ispf.jaamsim.jar").isBlank());
    }

    /**
     * JaamSim 2026-09 returns exit 0 with empty {@code .rep} on JDK 25 (verified).
     * Prefer an explicit {@code -Dispf.jaamsim.java=…}, then a JDK 17–21 install, else
     * the current JVM (and fail later if the report is empty).
     */
    static String currentJavaBinary() {
        String prop = System.getProperty("ispf.jaamsim.java");
        if (prop != null && !prop.isBlank() && Files.isExecutable(Path.of(prop))) {
            return prop;
        }
        for (String candidate : List.of(
                "/usr/lib/jvm/java-21-openjdk-amd64/bin/java",
                "/usr/lib/jvm/java-17-openjdk-amd64/bin/java",
                "/usr/lib/jvm/temurin-21-jdk-amd64/bin/java",
                "/usr/lib/jvm/temurin-17-jdk-amd64/bin/java"
        )) {
            if (Files.isExecutable(Path.of(candidate))) {
                return candidate;
            }
        }
        String home = System.getProperty("java.home");
        if (home != null && !home.isBlank()) {
            Path bin = Path.of(home, "bin", "java");
            if (Files.isExecutable(bin)) {
                return bin.toString();
            }
        }
        Optional<String> cmd = ProcessHandle.current().info().command();
        return cmd.filter(s -> !s.isBlank()).orElse("java");
    }

    static Path resolveJar() throws Exception {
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
        System.out.printf("JaamSim: downloading %s → %s%n", DOWNLOAD, jar);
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

    static void assertSha256(Path jar) throws Exception {
        String actual = sha256(jar);
        assertThat(actual)
                .as("JaamSim jar sha256 must match pin %s", JAR_SHA256)
                .isEqualToIgnoringCase(JAR_SHA256);
    }

    static String sha256(Path file) throws Exception {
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

    static void extractCfg(Path jar, String entryName, Path dest) throws IOException {
        try (JarFile jf = new JarFile(jar.toFile())) {
            ZipEntry e = jf.getEntry(entryName);
            assertThat(e).as("example cfg %s in %s", entryName, jar).isNotNull();
            try (InputStream in = jf.getInputStream(e)) {
                Files.copy(in, dest);
            }
        }
    }

    /** Run an arbitrary JaamSim/java command; used by the GUI vs headless probe. */
    static Proc run(List<String> cmd, Path cwd, long timeoutSec) throws Exception {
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
            return new Proc(124, "TIMEOUT after " + timeoutSec + "s cmd=" + cmd + "\n" + partial, cwd);
        }
        String out = Files.isRegularFile(outFile)
                ? Files.readString(outFile, StandardCharsets.UTF_8)
                : "";
        return new Proc(p.exitValue(), out, cwd);
    }

    static Proc runHeadlessBatch(Path jar, Path cfg, Path work, long timeoutSec) throws Exception {
        // Absolute cfg path — JaamSim writes .rep / -Logger.log beside the cfg.
        Path cfgAbs = cfg.toAbsolutePath().normalize();
        List<String> cmd = List.of(
                currentJavaBinary(),
                "-Djava.awt.headless=true",
                "-jar", jar.toAbsolutePath().normalize().toString(),
                "-headless", "-batch", cfgAbs.toString()
        );
        Proc proc = run(cmd, work, timeoutSec);
        Path rep = work.resolve(stripExt(cfg.getFileName().toString()) + ".rep");
        if (!Files.isRegularFile(rep) || Files.size(rep) < 64) {
            throw new AssertionError(
                    "JaamSim wrote empty/missing report " + rep
                            + " (exit=" + proc.exit() + "). "
                            + "JaamSim 2026-09 is known to no-op on JDK 25 under -headless -batch; "
                            + "pass -Dispf.jaamsim.java=/path/to/java-21. cmd=" + cmd
                            + " out=" + proc.combined());
        }
        return proc;
    }

    private static String stripExt(String name) {
        int i = name.lastIndexOf('.');
        return i > 0 ? name.substring(0, i) : name;
    }

    /**
     * Mean sojourn in the same numeric unit as ISPF minutes (JaamSim configs use seconds
     * with identical numeric rates).
     */
    static double meanSojournFromReport(Path work, String cfgStem) throws IOException {
        Path rep = work.resolve(cfgStem + ".rep");
        assertThat(rep).as("JaamSim report %s", rep).exists();
        String text = Files.readString(rep, StandardCharsets.UTF_8);
        Matcher m = SAMPLE_AVG.matcher(text);
        assertThat(m.find()).as("Stats SampleAverage in %s", rep).isTrue();
        double avg = Double.parseDouble(m.group(1));
        String unit = m.group(2);
        // JaamSim reports TimeUnit samples in hours when DisplayedUnits default to h.
        if ("h".equals(unit)) {
            return avg * 3600.0;
        }
        if ("min".equals(unit)) {
            return avg * 60.0;
        }
        return avg;
    }

    static List<Double> sojournsFromLogger(Path work, String cfgStem, int cap) throws IOException {
        Path log = work.resolve(cfgStem + "-Logger.log");
        assertThat(log).as("EntityLogger %s", log).exists();
        List<Double> out = new ArrayList<>();
        for (String line : Files.readAllLines(log, StandardCharsets.UTF_8)) {
            String[] parts = line.split("\t");
            if (parts.length < 3) {
                continue;
            }
            try {
                Double.parseDouble(parts[0]);
                double s = Double.parseDouble(parts[parts.length - 1]);
                out.add(s);
                if (out.size() >= cap) {
                    break;
                }
            } catch (NumberFormatException ignored) {
                // header / metadata rows
            }
        }
        return out;
    }

    record Proc(int exit, String combined, Path work) {
    }
}
