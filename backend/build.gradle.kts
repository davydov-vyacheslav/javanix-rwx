plugins {
    java
    alias(libs.plugins.spring.boot)
    alias(libs.plugins.openapi.generator)
    // only so that bootJar runs processAot; no native image is built
    alias(libs.plugins.graalvm.native)
}

group = "com.javanix"
// both come from the portal's scripts/ci/version.sh (infrastructure repository) in CI and the image build; .git is not in the Docker context, so the commit is never read here
version = providers.gradleProperty("appVersion").getOrElse("0.1.0-SNAPSHOT")
val gitSha = providers.gradleProperty("gitSha").getOrElse("unknown")

java {
    toolchain {
        languageVersion = JavaLanguageVersion.of(25)
    }
}

repositories {
    mavenCentral()
    // the portal's shared libraries: a static Maven repository on GitHub Pages, public, no credentials
    maven {
        url = uri("https://davydov-vyacheslav.github.io/javanix-infrastructure/maven")
        content { includeGroup("com.javanix.portal") }
    }
}


dependencies {
    implementation(platform(org.springframework.boot.gradle.plugin.SpringBootPlugin.BOM_COORDINATES))
    implementation(platform(libs.spring.modulith.bom))

    implementation("org.springframework.boot:spring-boot-starter-webmvc")
    implementation("org.springframework.boot:spring-boot-starter-restclient")
    implementation("org.springframework.boot:spring-boot-starter-actuator")
    runtimeOnly("io.micrometer:micrometer-registry-prometheus")
    implementation("org.springframework.boot:spring-boot-starter-data-jpa")
    implementation("org.springframework.boot:spring-boot-starter-flyway")
    implementation("org.springframework.boot:spring-boot-starter-validation")
    implementation("org.springframework.boot:spring-boot-starter-security")
    implementation("org.springframework.boot:spring-boot-starter-security-oauth2-client")
    implementation("org.springframework.boot:spring-boot-starter-session-jdbc")
    implementation("org.springframework.modulith:spring-modulith-starter-core")

    // OIDC login and session security, problem details, request size limit, SPA resources (autoconfigured; the app brings Spring)
    implementation(libs.javanix.common.identity)
    implementation(libs.javanix.common.web)

    implementation("com.github.ben-manes.caffeine:caffeine")
    implementation("org.flywaydb:flyway-database-postgresql")
    runtimeOnly("org.postgresql:postgresql")

    implementation("org.mapstruct:mapstruct:1.6.3")
    annotationProcessor("org.mapstruct:mapstruct-processor:1.6.3")

    testImplementation("org.springframework.boot:spring-boot-starter-test")
    testImplementation("org.springframework.boot:spring-boot-starter-webmvc-test")
    testImplementation("org.springframework.boot:spring-boot-testcontainers")
    testImplementation("org.springframework.security:spring-security-test")
    testImplementation("org.testcontainers:testcontainers")
    testImplementation("org.testcontainers:testcontainers-postgresql")
    testImplementation("org.testcontainers:testcontainers-junit-jupiter")
    testImplementation("org.springframework.modulith:spring-modulith-starter-test")
    testImplementation(libs.javanix.common.testkit)
    // the only allowed stub, and only for external HTTP (provider APIs); standalone shades Jetty and Jackson
    testImplementation(libs.wiremock.standalone)
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")
}

springBoot {
    buildInfo {
        properties {
            additional = mapOf("commit" to gitSha)
        }
    }
}

tasks.bootJar {
    archiveFileName = "rwx.jar"
    // AOT output rides in the jar; it is used only when the image sets -Dspring.aot.enabled=true
    classpath(sourceSets["aot"].output)
}

// @ConditionalOnManagementPort is decided at AOT time: without a port here the management chain and server are compiled out
tasks.processAot {
    args("--management.server.port=8081")
}

tasks.processResources {
    providers.gradleProperty("frontendDist").orNull?.let { dist ->
        from(dist) { into("static") }
    }
}

tasks.test {
    useJUnitPlatform()
    systemProperty("expected.version", version.toString())
    systemProperty("expected.commit", gitSha)
}

val openApiOutput = layout.buildDirectory.dir("generated/openapi")

openApiGenerate {
    generatorName = "spring"
    library = "spring-boot"
    inputSpec = layout.projectDirectory.file("../api/openapi.yaml")
    outputDir = openApiOutput
    apiPackage = "com.javanix.rwx.api"
    modelPackage = "com.javanix.rwx.api.model"
    // only the api and model classes; no Application/config/pom supporting files
    globalProperties = mapOf("apis" to "", "models" to "", "supportingFiles" to "false")
    configOptions = mapOf(
        "interfaceOnly" to "true",
        "useSpringBoot3" to "true",
        "useTags" to "true",
        "delegatePattern" to "false",
        "skipDefaultInterface" to "true",
        "useBeanValidation" to "true",
        "openApiNullable" to "false",
        "documentationProvider" to "none",
        "annotationLibrary" to "none",
        "dateLibrary" to "java8",
        "useResponseEntity" to "true",
    )
}

sourceSets.main {
    java.srcDir(openApiOutput.map { it.dir("src/main/java") })
}

tasks.compileJava {
    dependsOn(tasks.openApiGenerate)
}

// the native plugin hooks test AOT processing into `test` and puts its output on the test classpath; tests run on plain classes
listOf(tasks.processTestAot, tasks.compileAotTestJava, tasks.processAotTestResources).forEach { it { enabled = false } }
