plugins {
	kotlin("jvm") version "2.2.21"
	kotlin("plugin.spring") version "2.2.21"
	kotlin("plugin.jpa") version "2.2.21"
	kotlin("plugin.allopen") version "2.2.21"
	id("org.springframework.boot") version "4.0.3"
	id("io.spring.dependency-management") version "1.1.7"
}

// JPA-наследование (Event, GameResult) требует open-классов: data class наследовать нельзя,
// а Hibernate проксирует только не-final классы.
allOpen {
	annotation("jakarta.persistence.Entity")
	annotation("jakarta.persistence.MappedSuperclass")
	annotation("jakarta.persistence.Embeddable")
}

group = "ru.gohasoft"
version = "0.0.1-SNAPSHOT"
description = "Project for table top club Wondering Table"

java {
	toolchain {
		languageVersion = JavaLanguageVersion.of(17)
	}
}

repositories {
	google { content { includeGroupByRegex("androidx[.].*") } }
	mavenCentral()
}

dependencies {
	implementation(project(":remote-ui"))
	implementation("androidx.compose.remote:remote-creation-jvm:1.0.0-alpha26")
	implementation("org.springframework.boot:spring-boot-starter-data-jpa")
	implementation("org.springframework.boot:spring-boot-starter-web")
	implementation("org.springframework.boot:spring-boot-starter-mail")
	implementation("org.springframework.boot:spring-boot-starter-security")
	implementation("com.google.firebase:firebase-admin:9.11.0")
	implementation("org.springframework.security:spring-security-crypto")
	implementation("org.springframework.boot:spring-boot-starter-validation")
	implementation("io.projectreactor.kotlin:reactor-kotlin-extensions")
	implementation("org.jetbrains.kotlin:kotlin-reflect")
	// Boot 4 использует Jackson 3 (группа tools.jackson), а не Jackson 2 (com.fasterxml).
	// Без KotlinModule Jackson игнорирует нуллабельность и значения по умолчанию:
	// отсутствующее в JSON поле попадало бы как null в non-null свойство DTO.
	implementation("tools.jackson.module:jackson-module-kotlin")
	implementation("org.jetbrains.kotlinx:kotlinx-coroutines-reactor")
	testImplementation("org.springframework.boot:spring-boot-starter-test")
	// Boot 4 вынес MockMvc-слайс (@AutoConfigureMockMvc) в отдельный модуль.
	testImplementation("org.springframework.boot:spring-boot-starter-webmvc-test")
	testImplementation("io.projectreactor:reactor-test")
	testImplementation("org.jetbrains.kotlin:kotlin-test-junit5")
	testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test")
	testImplementation("org.springframework.security:spring-security-test")
	testImplementation("org.springframework.boot:spring-boot-testcontainers")
	testImplementation(platform("org.testcontainers:testcontainers-bom:1.21.3"))
	testImplementation("org.testcontainers:junit-jupiter")
	testImplementation("org.testcontainers:postgresql")
	testImplementation("io.mockk:mockk:1.14.2")
	testRuntimeOnly("org.junit.platform:junit-platform-launcher")

	implementation("me.paulschwarz:spring-dotenv:4.0.0")
	implementation("org.postgresql:postgresql:42.7.10")
	compileOnly("jakarta.servlet:jakarta.servlet-api:6.1.0")
	implementation("io.jsonwebtoken:jjwt-api:0.12.6")
	runtimeOnly("io.jsonwebtoken:jjwt-impl:0.12.6")
	runtimeOnly("io.jsonwebtoken:jjwt-jackson:0.12.6")
}

kotlin {
	compilerOptions {
		freeCompilerArgs.addAll("-Xjsr305=strict", "-Xannotation-default-target=param-property")
	}
}

// Remote Compose alpha26 uses the JVM default charset when serializing text.
tasks.withType<JavaExec>().configureEach {
    systemProperty("file.encoding", "UTF-8")
}

tasks.withType<Test> {
    systemProperty("file.encoding", "UTF-8")
	useJUnitPlatform()
}

tasks.register<JavaExec>("generateSupportLayout") {
    group = "remote ui"
    description = "Compile the local Kotlin support layout into JSON for review"
    classpath = sourceSets.test.get().runtimeClasspath
    mainClass.set("ru.gohasoft.wanderingtable.remoteui.SupportLayoutKt")
    val output = layout.buildDirectory.file("remote-ui/support/layout.json")
    outputs.file(output)
    args(output.get().asFile.absolutePath)
}

tasks.register<JavaExec>("generateNewsCard") {
    group = "remote ui"
    description = "Build the example news component, dictionaries and Android test fixtures"
    classpath = sourceSets.test.get().runtimeClasspath
    mainClass.set("ru.gohasoft.wanderingtable.remoteui.NewsCardLayoutKt")
    val output = layout.buildDirectory.dir("remote-ui/news-card")
    outputs.dir(output)
    args(output.get().asFile.absolutePath)
}

tasks.register<JavaExec>("remoteUi") {
    group = "remote ui"
    description = "Validate, upload or publish a Remote UI draft (use --args=help)"
    classpath = sourceSets.test.get().runtimeClasspath
    mainClass.set("ru.gohasoft.wanderingtable.remoteui.RemoteUiCliKt")
}
