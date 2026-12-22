rootProject.name = "build-logic"

dependencyResolutionManagement {
    repositories { mavenCentral(); gradlePluginPortal() }
    versionCatalogs {
        // Reuse the root version catalog so versions are declared in exactly one place.
        create("libs") { from(files("../gradle/libs.versions.toml")) }
    }
}
