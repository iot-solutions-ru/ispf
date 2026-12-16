package com.ispf.plugin.sim.engine;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIf;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Optional JaamSim headless probe (not §5 KPI parity, not pr-fast).
 * <p>
 * Default {@code Main-Class: com.jaamsim.ui.GUIFrame} throws
 * {@link java.awt.HeadlessException} under {@code -Djava.awt.headless=true}.
 * Non-GUI path {@code -headless -batch &lt;cfg&gt;} exits 0 on JaamSim v2026-09.
 * <p>
 * Opt-in: {@code ISPF_JAAMSIM_PROBE=1} / {@code ISPF_JAAMSIM_DES=1} /
 * {@code -Dispf.jaamsim.jar=/path} (Gradle forwards the property into the test JVM)
 * or {@code -PincludeTags=jaamsim}. Tagged {@code jaamsim} so default {@code test}
 * excludes it unless one of those opt-ins is set. See {@code reference/README.md}.
 */
@Tag("jaamsim")
@EnabledIf("jaamsimProbeEnabled")
class JaamSimHeadlessProbeTest {

    private static final String EXAMPLE_CFG =
            "resources/examples/Basic_Objects/DowntimeEntity Example - Server.cfg";

    /** Used by {@link EnabledIf}. */
    @SuppressWarnings("unused")
    static boolean jaamsimProbeEnabled() {
        return JaamSimSupport.probeEnabled();
    }

    @Test
    void headlessBatchRunsAndDefaultMainThrowsHeadlessException() throws Exception {
        Path jar = JaamSimSupport.resolveJar();
        Path work = Files.createTempDirectory("jaamsim-probe-");
        Path cfg = work.resolve("server.cfg");
        JaamSimSupport.extractCfg(jar, EXAMPLE_CFG, cfg);
        String javaBin = JaamSimSupport.currentJavaBinary();

        JaamSimSupport.Proc gui = JaamSimSupport.run(List.of(
                javaBin, "-Djava.awt.headless=true", "-jar", jar.toString()
        ), work, 30);
        assertThat(gui.combined())
                .as("default GUIFrame.main under -Djava.awt.headless=true must throw HeadlessException")
                .contains("java.awt.HeadlessException")
                .contains("com.jaamsim.ui.GUIFrame.main");
        assertThat(gui.exit()).as("GUI main should fail in headless CI").isNotEqualTo(0);

        JaamSimSupport.Proc batch = JaamSimSupport.run(List.of(
                javaBin, "-Djava.awt.headless=true", "-jar", jar.toString(),
                "-headless", "-batch", cfg.getFileName().toString()
        ), work, 120);
        assertThat(batch.combined())
                .as("headless batch must not raise HeadlessException; out=%s", batch.combined())
                .doesNotContain("HeadlessException");
        assertThat(batch.exit())
                .as("JaamSim -headless -batch should exit 0; out=%s", batch.combined())
                .isEqualTo(0);

        System.out.printf(
                "JaamSim probe: jar=%s GUI_exit=%d (HeadlessException) batch_exit=%d (OK)%n",
                jar, gui.exit(), batch.exit());
    }
}
