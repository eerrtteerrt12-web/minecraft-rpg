// Windows 에서는 빌드 산출물을 OneDrive 밖(C:\isekai-build\fabric)에 둔다: 한글 경로·동기화 잠금으로 테스트/빌드가 깨지는 문제 회피.
// 다른 OS 에서는 각 프로젝트의 build/ 폴더를 그대로 쓴다.
if (System.getProperty("os.name").lowercase().startsWith("windows")) {
    allprojects {
        layout.buildDirectory.set(file("C:/isekai-build/fabric/${project.name}"))
    }
}
