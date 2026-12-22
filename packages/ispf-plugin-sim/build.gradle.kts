plugins {
    `java-library`
}

dependencies {
    api(project(":packages:ispf-core"))
    api(project(":packages:ispf-expression"))

    testImplementation("org.junit.jupiter:junit-jupiter:6.1.3")
    testImplementation("org.assertj:assertj-core:3.27.7")
    testImplementation("tools.jackson.core:jackson-databind:3.3.1")
}

tasks.test {
    useJUnitPlatform {
        // Microbench / JaamSim jar download — keep out of pr-fast unless explicitly opted in.
        // Opt-in: -PincludeTags=jaamsim|benchmark, or ISPF_JAAMSIM_PROBE=1 / ISPF_JAAMSIM_DES=1,
        // or -Dispf.jaamsim.jar=… / -Pispf.jaamsim.jar=… (also forwarded into the test JVM below).
        val include = project.findProperty("includeTags")?.toString()
        val jaamsimOptIn = jaamsimOptIn()
        when (include) {
            "benchmark" -> includeTags("benchmark")
            "jaamsim" -> includeTags("jaamsim")
            else -> {
                excludeTags("benchmark")
                if (!jaamsimOptIn) {
                    excludeTags("jaamsim")
                }
            }
        }
    }
    // Env/property opt-in must invalidate UP-TO-DATE after a green default run.
    inputs.property("ispf.jaamsim.probe", System.getenv("ISPF_JAAMSIM_PROBE") ?: "")
    inputs.property("ispf.jaamsim.des", System.getenv("ISPF_JAAMSIM_DES") ?: "")
    inputs.property(
        "ispf.jaamsim.jar",
        System.getProperty("ispf.jaamsim.jar")
            ?: project.findProperty("ispf.jaamsim.jar")?.toString()
            ?: ""
    )
    // Gradle does not forward -D props into forked test JVMs by default.
    listOf("ispf.jaamsim.jar", "ispf.jaamsim.java").forEach { key ->
        val value = System.getProperty(key)?.takeIf { it.isNotBlank() }
            ?: project.findProperty(key)?.toString()?.takeIf { it.isNotBlank() }
        if (value != null) {
            systemProperty(key, value)
        }
    }
}

fun Project.jaamsimOptIn(): Boolean {
    if (System.getenv("ISPF_JAAMSIM_PROBE") == "1") return true
    if (System.getenv("ISPF_JAAMSIM_DES") == "1") return true
    if (!System.getProperty("ispf.jaamsim.jar").isNullOrBlank()) return true
    if (findProperty("ispf.jaamsim.jar")?.toString()?.isNotBlank() == true) return true
    return false
}
