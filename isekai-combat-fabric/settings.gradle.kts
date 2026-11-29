pluginManagement {
    repositories {
        maven("https://maven.fabricmc.net/") {
            name = "Fabric"
        }
        gradlePluginPortal()
        mavenCentral()
    }
}

rootProject.name = "isekai-combat-fabric"
// shared: 서버 판정·클라이언트 그리기 공용 계산(마인크래프트 없음)
// mod: Fabric 모드 하나(서버 + 클라이언트). 예전 plugin(Paper) + client-mod(Fabric)을 합친 것
include("shared", "mod")
