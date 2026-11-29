plugins {
    `java-library`
}

group = "com.isekai.combat"
version = "0.2.0"

repositories {
    mavenCentral()
}

sourceSets {
    create("gen") {
        compileClasspath += sourceSets.main.get().output + sourceSets.main.get().compileClasspath
        runtimeClasspath += output + compileClasspath
    }
}

dependencies {
    api("com.google.code.gson:gson:2.11.0")
    testImplementation("org.junit.jupiter:junit-jupiter:5.10.3")
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")
}

java {
    toolchain {
        languageVersion.set(JavaLanguageVersion.of(21))
    }
}

tasks.withType<JavaCompile>().configureEach {
    options.encoding = "UTF-8"
}

tasks.test {
    useJUnitPlatform()
}

// 모델·모션 생성기(Blockbench 내보내기 대신). 결과: mod 리소스(원본 하나, 서버 판정과 클라이언트 그리기가 같이 읽음)
val clientAssets = rootProject.file("mod/src/main/resources/assets/isekaicombat")
tasks.register<JavaExec>("genAssets") {
    group = "isekai"
    description = "플레이어·검·골렘·허수아비 모델과 모션 JSON 생성"
    classpath = sourceSets["gen"].runtimeClasspath
    mainClass.set("com.isekai.combat.gen.GenMain")
    args(clientAssets.absolutePath, (project.findProperty("which") ?: "all").toString())
    // 생성기가 이전 결과를 읽지 않도록 클래스패스에는 main 출력만(리소스 없음)
}
// 개발용: 만들어진 모션을 옆·앞 그림으로(build-logs/pose-preview-*.png)
tasks.register<JavaExec>("previewPoses") {
    group = "isekai"
    classpath = sourceSets["gen"].runtimeClasspath + files(rootProject.file("mod/src/main/resources"))
    mainClass.set("com.isekai.combat.gen.PosePreview")
    args(rootProject.file("build-logs").absolutePath)
    systemProperty("java.awt.headless", "true")
}
