plugins {
    java
}

group = "com.isekai.combat"
version = "0.2.0"

repositories {
    mavenCentral()
    maven("https://repo.papermc.io/repository/maven-public/")
}

dependencies {
    implementation(project(":shared"))
    compileOnly("io.papermc.paper:paper-api:1.21.8-R0.1-SNAPSHOT")
    testImplementation("io.papermc.paper:paper-api:1.21.8-R0.1-SNAPSHOT")
    testImplementation("org.junit.jupiter:junit-jupiter:5.10.3")
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")
}

java {
    toolchain {
        languageVersion.set(JavaLanguageVersion.of(21))
    }
}

// 00번 3.1 / 02번 10장: 모션·모델 원본은 client-mod 에 하나. 서버는 빌드 때 같은 파일을 복사해 쓴다.
val syncMotionAndGeoFromClientMod by tasks.registering(Copy::class) {
    val src = project(":client-mod").file("src/main/resources/assets/isekaicombat")
    from(src) {
        include("player_animations/**", "geckolib/models/**", "geckolib/animations/**")
        into("assets/isekaicombat")
    }
    into(layout.buildDirectory.dir("generated-motion-resources"))
}

sourceSets.main {
    resources.srcDir(syncMotionAndGeoFromClientMod)
}

tasks.processResources {
    dependsOn(syncMotionAndGeoFromClientMod)
}

tasks.withType<JavaCompile>().configureEach {
    options.encoding = "UTF-8"
    options.release.set(21)
}

tasks.jar {
    archiveBaseName.set("IsekaiCombatPhase1")
    from(project(":shared").sourceSets.main.get().output)
    duplicatesStrategy = DuplicatesStrategy.EXCLUDE
}

tasks.test {
    useJUnitPlatform()
    testLogging {
        events("passed", "skipped", "failed")
        showStandardStreams = true
        exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL
    }
}
