plugins { java }

group = "com.joyn.bms"
version = "0.0.1-SNAPSHOT"

java {
    toolchain { languageVersion = JavaLanguageVersion.of(25) }
}

repositories { mavenCentral() }

tasks.withType<JavaCompile>().configureEach {
    options.encoding = "UTF-8"
    options.compilerArgs.add("-parameters") // keeps param names for Spring binding
}

tasks.withType<Test>().configureEach { useJUnitPlatform() }
