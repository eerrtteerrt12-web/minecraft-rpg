# 이세계 근접전투 — Fabric 모드 하나로 합친 버전

`isekai-combat-phase1`의 **Paper 플러그인(plugin) + Fabric 클라이언트 모드(client-mod)** 를 **Fabric 모드 하나**로 합쳤습니다.
서버와 클라이언트 모두 같은 jar 하나를 넣으면 되고, 싱글플레이에서도 바로 돌아갑니다.

## 빌드
JDK 21 필요. 이 폴더에서:
```
gradlew :mod:build
```
결과: `mod/build/libs/isekai-combat-0.3.0.jar` (Windows는 `C:\isekai-build\fabric\mod\libs\`)

테스트: `gradlew :mod:test` (원래 인수 테스트 26개)

## 설치 (서버·클라이언트 둘 다)
`mods/` 폴더에 넣기: **이 모드 jar + Fabric API 0.136.1+1.21.8 + GeckoLib 5.2.2** (Fabric Loader 0.16.14 이상, 마인크래프트 1.21.8)

- Paper 서버는 더 이상 필요 없습니다. **Fabric 서버**를 쓰거나 싱글플레이로 시험하세요.
- 설정 파일: `config/isekaicombat/config.json` (예전 config.yml), `config/isekaicombat/combat-tuning.json` (전투 수치)
- 명령어는 그대로 `/train ...` (OP), 키도 그대로(R 전투 모드, J 훈련장, K 상태창)

## 무엇이 바뀌었나
| 예전 | 지금 |
|---|---|
| 보스 = 바닐라 철골렘의 AI를 끄고 겉모습만 바꿈 | 정식 몹 `isekaicombat:rusted_warden` |
| 허수아비 = 투명 갑옷 거치대 | 정식 몹 `isekaicombat:training_dummy` |
| 아이템 = 철검·종이·물약·바다의 심장·철 조각에 이름만 바꿈 | 정식 아이템 5개 (`isekaicombat:apprentice_sword` 등) |
| 효과음 이름만 사용 | 정식 등록된 소리 24개 |
| 성장 데이터 = Paper PDC | 플레이어 저장 파일(Fabric 데이터 첨부 `isekaicombat:profile`) |
| 서버(Paper)·모드에서 통신 형식 따로 등록 | 모드 한 곳에서 등록(형식은 그대로) |

판정·전투·보스 로직은 **한 줄도 바꾸지 않고** 그대로 옮겼습니다. 화면과 판정이 같은 모션 파일을 쓰는 구조도 그대로입니다.

## 폴더
```
shared/              서버 판정·클라이언트 그리기 공용 계산 (그대로)
mod/src/main/        공용(서버에서도 실행)
  java/.../server/     전투 판정·보스·허수아비·/train  ← 예전 plugin
  java/.../server/platform/  판정 코드가 게임에 하는 일 목록(인터페이스)
  java/.../fabric/     마인크래프트 연결: 등록(아이템·몹·소리), 이벤트, 명령, 저장
  resources/assets/    모델·모션·그림·소리 (서버 판정도 같은 파일을 읽음)
mod/src/client/      클라이언트 전용: 입력·카메라·HUD·화면·그리기 ← 예전 client-mod
mod/src/test/        인수 테스트
```
판정 코드(`server/`)는 마인크래프트 클래스를 직접 부르지 않고 `platform/` 인터페이스만 씁니다.
그래서 마인크래프트 없이도 컴파일·테스트할 수 있고, 마인크래프트 버전이 바뀌어도 `fabric/` 폴더만 고치면 됩니다.

모션 생성기는 그대로: `gradlew :shared:genAssets` (결과가 `mod/src/main/resources/assets/isekaicombat/`로 감)
