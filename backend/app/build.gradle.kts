// Spring Boot 진입점과 REST API(각 영역의 api와 com.traid.support.web), application*.yml. bootRun·bootJar는 이 모듈에만 있다.
plugins {
    kotlin("plugin.spring")
    id("org.springframework.boot")
}

dependencies {
    implementation(project(":infra"))
    implementation("org.springframework.boot:spring-boot-starter-actuator")
    implementation("org.springframework.boot:spring-boot-starter-validation")
    implementation("org.springframework.boot:spring-boot-starter-webmvc")

    testImplementation(testFixtures(project(":application")))
    testImplementation("org.springframework.boot:spring-boot-starter-actuator-test")
    testImplementation("org.springframework.boot:spring-boot-starter-data-jpa-test")
    testImplementation("org.springframework.boot:spring-boot-starter-flyway-test")
    testImplementation("org.springframework.boot:spring-boot-starter-validation-test")
    testImplementation("org.springframework.boot:spring-boot-starter-webmvc-test")
    testImplementation("io.mockk:mockk:1.14.5")
    testImplementation("com.squareup.okhttp3:mockwebserver:4.12.0")
    testImplementation("com.tngtech.archunit:archunit-junit5:1.4.1")
    testImplementation("io.zonky.test:embedded-postgres:2.1.1")
    testImplementation(platform("io.zonky.test.postgres:embedded-postgres-binaries-bom:17.5.0"))
    testRuntimeOnly("io.zonky.test.postgres:embedded-postgres-binaries-darwin-arm64v8")
    testRuntimeOnly("io.zonky.test.postgres:embedded-postgres-binaries-windows-amd64")
    testRuntimeOnly("io.zonky.test.postgres:embedded-postgres-binaries-linux-amd64")
}

// 화면(web/dist)을 boot jar의 static/ 에 넣는다. bootJar를 만들 때나 -PwithWeb 일 때만 npm을 부른다.
// 평소의 ./gradlew check 는 Node 없이 돈다.
val webDir = rootProject.layout.projectDirectory.dir("web")
val buildWeb by tasks.registering(Exec::class) {
    workingDir = webDir.asFile
    val npm = listOf("/opt/homebrew/bin/npm", "/usr/local/bin/npm").firstOrNull { file(it).exists() } ?: "npm"
    if (org.gradle.internal.os.OperatingSystem
            .current()
            .isWindows
    ) {
        commandLine("cmd", "/c", "npm", "run", "build")
    } else {
        commandLine(npm, "run", "build")
    }
    inputs.dir(webDir.dir("src"))
    inputs.files(webDir.file("index.html"), webDir.file("package.json"), webDir.file("vite.config.ts"))
    outputs.dir(webDir.dir("dist"))
}

tasks.bootJar {
    dependsOn(buildWeb)
    from(webDir.dir("dist")) { into("BOOT-INF/classes/static") }
}

if (providers.gradleProperty("withWeb").isPresent) {
    tasks.processResources {
        dependsOn(buildWeb)
        from(webDir.dir("dist")) { into("static") }
    }
}
