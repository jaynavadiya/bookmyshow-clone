plugins {
    id("bms.java-conventions")
    id("org.springframework.boot")
    id("io.spring.dependency-management")
}

val libs = the<VersionCatalogsExtension>().named("libs")

// Boot BOM is imported by the boot plugin; add Spring Cloud's.
dependencyManagement {
    imports {
        mavenBom(libs.findLibrary("spring-cloud-bom").get().get().toString())
    }
}

// No web starter here on purpose: the gateway is reactive, the others are servlet.
dependencies {
    "implementation"("org.springframework.boot:spring-boot-starter-actuator")
    "testImplementation"("org.springframework.boot:spring-boot-starter-test")
    "testRuntimeOnly"("org.junit.platform:junit-platform-launcher")
}
