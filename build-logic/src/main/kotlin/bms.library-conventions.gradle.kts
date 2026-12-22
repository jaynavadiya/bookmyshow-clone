plugins {
    id("bms.java-conventions")
    `java-library`
    id("io.spring.dependency-management")
}

val libs = the<VersionCatalogsExtension>().named("libs")

// BOMs only: versions are managed, but no executable boot jar is produced.
dependencyManagement {
    imports {
        mavenBom(libs.findLibrary("spring-boot-bom").get().get().toString())
        mavenBom(libs.findLibrary("spring-cloud-bom").get().get().toString())
    }
}
