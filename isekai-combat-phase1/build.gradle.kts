// 빌드 산출물은 OneDrive 밖(C:\isekai-build)에 둔다: 한글 경로·동기화 잠금으로 테스트/빌드가 깨지는 문제 회피.
allprojects {
    layout.buildDirectory.set(file("C:/isekai-build/${project.name}"))
}

// 이 PC에 git이 없어서, 로컬 체크포인트용으로 Maven Central의 JGit 명령줄 도구를 받아 둔다(tools/git.ps1에서 사용).
repositories { mavenCentral() }
val jgit by configurations.creating
dependencies {
    jgit("org.eclipse.jgit:org.eclipse.jgit.pgm:6.10.0.202406032230-r")
}
tasks.register<Copy>("fetchJgit") {
    from(jgit)
    into("C:/isekai-build/jgit")
}
