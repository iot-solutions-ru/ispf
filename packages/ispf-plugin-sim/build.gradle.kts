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
        // 2M-event calendar / DES microbench — keep out of pr-fast; run with -PincludeTags=benchmark
        if (project.hasProperty("includeTags") && project.property("includeTags") == "benchmark") {
            includeTags("benchmark")
        } else {
            excludeTags("benchmark")
        }
    }
}
