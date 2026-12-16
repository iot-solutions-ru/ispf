plugins {
    `java-library`
}

dependencies {
    api(project(":packages:ispf-core"))
    api(project(":packages:ispf-expression"))

    testImplementation("org.junit.jupiter:junit-jupiter:6.1.3")
    testImplementation("org.assertj:assertj-core:3.27.7")
    testImplementation("tools.jackson.core:jackson-databind:3.2.3")
}

tasks.test {
    useJUnitPlatform {
        // Microbench / JaamSim jar download — keep out of pr-fast.
        // Run with -PincludeTags=benchmark or -PincludeTags=jaamsim.
        val include = project.findProperty("includeTags")?.toString()
        when (include) {
            "benchmark" -> includeTags("benchmark")
            "jaamsim" -> includeTags("jaamsim")
            else -> {
                excludeTags("benchmark")
                excludeTags("jaamsim")
            }
        }
    }
}
