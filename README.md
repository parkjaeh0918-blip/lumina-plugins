# Lumina 플러그인

한국 마인크래프트 서버 루미나에서 직접 만든 Paper/Folia 플러그인 중 다른 서버에서도 쓸 수 있는 것을 모은 저장소다. 행동 기반 봇 감지 모델(BADM)의 개발 방식 문서도 포함한다.

## 구성

- `plugins/`: 플러그인 6개. 폴더마다 소스(`src/`), `plugin.yml`과 예시 설정(`resources/`), 설명(`README.md`)이 있다.
- `PLUGINS.md`: 플러그인 목록, 공개하지 않은 플러그인과 그 이유
- `badm/METHOD.md`: 봇 감지 모델 개발 방식
- `badm/data-sample/`: 시험 서버에서 봇을 실행해 모은 이동 데이터 표본
- `build.ps1`, `build.sh`: JAR 빌드 스크립트
- `ci/pom.xml`, `.github/workflows/`: 자동 빌드와 배포 설정

## 요구 사항

- 서버: Minecraft 26.1.x, Paper 또는 Folia. Folia 지원 여부는 플러그인마다 다르다 (아래 검증 결과 참고).
- 빌드: JDK 25 이상. Paper 26.1 API가 Java 25 클래스 파일이라서 빌드에는 25가 필요하다. 결과 JAR은 Java 21 바이트코드다.
- 게임 안 메시지는 모두 한국어다.

## 빌드

1. 저장소 최상위에 `libs/` 폴더를 만들고 컴파일용 라이브러리를 넣는다. 방법은 둘 중 하나다.
   - Maven이 있으면 `mvn -f ci/pom.xml dependency:copy-dependencies -DoutputDirectory=../libs`를 실행한다. Paper API, JetBrains annotations, floodgate API를 받는다.
   - Maven이 없으면 Paper 서버를 한 번 실행한 뒤 생긴 `libraries/` 폴더를 `libs/` 안에 복사한다. LuminaLeisure를 빌드하려면 floodgate 플러그인 JAR도 `libs/`에 넣는다.
2. 빌드 스크립트를 실행한다.
   - Windows PowerShell: `./build.ps1`
   - Linux, macOS, Git Bash: `./build.sh`
   - 하나만 빌드: `./build.ps1 -Only LuminaWeather` 또는 `./build.sh libs LuminaWeather`
3. `out/` 폴더에 `<플러그인>-<버전>.jar`가 생긴다. 실패한 플러그인은 `out/.classes/<플러그인>.log`에 컴파일 오류가 남는다.

Gradle이나 Maven 프로젝트는 따로 두지 않았다. 스크립트는 `javac`와 `jar`만 쓴다.

## 설치

1. `out/`의 JAR을 서버 `plugins/` 폴더에 넣는다.
2. 서버를 재시작한다. `reload`는 쓰지 않는다.
3. 설정이 있는 플러그인은 첫 실행 때 `plugins/<플러그인>/config.yml`이 생긴다. 예시는 각 플러그인의 `resources/config.yml`에 있고 항목 설명은 플러그인 README에 있다. 수정한 뒤 서버를 재시작한다.

| 플러그인 | 설정 파일 |
|---|---|
| LuminaMinigames | 있음. `dedicated-world`의 월드가 있어야 켜진다. |
| LuminaTutorial | 있음. `world`의 월드가 있어야 튜토리얼이 동작한다. |
| LuminaLeisure | 있음 |
| LuminaDurabilitySync, LuminaLobbyBuilder, LuminaWeather | 없음 |

## 검증 결과

노트북의 시험 서버(평지 월드)에서 플러그인을 하나씩 넣고, 직접 만든 시험용 클라이언트 봇과 콘솔 명령으로 실제 동작을 확인했다. 켜지는지만 본 것이 아니라 메뉴를 열고 누르기, 명령 실행, 블록 배치 결과, 저장 파일 내용까지 확인했다.

- 서버: Paper 26.1.2 (build 74), Folia 26.1.2 (build 8)
- 실행 JDK: Temurin 25.0.4
- 빌드: JDK 25, `--release 21`
- 확인일: 2026-12-15

| 플러그인 | 버전 | Paper 26.1.2 | Folia 26.1.2 | 확인한 동작 |
|---|---|---|---|---|
| LuminaWeather | 1.0.0 | 통과 | 통과 | `weather rain`, `weather thunder`를 실행해도 맑음 유지. 클라이언트에 비 시작 신호가 가지 않음 |
| LuminaLobbyBuilder | 1.2.0 | 통과 | 통과 | check(겹침 검사), build, 겹칠 때 배치 거부, undo, labels/unlabels, recheck, rebuild, restore. 블록이 실제로 바뀌었는지 명령으로 확인. 권한 없는 플레이어는 명령 거부 |
| LuminaLeisure | 1.0.2 | 통과 | 통과 | 접속 안내, `/luminafun` 메뉴와 하위 화면 4개, 배지 화면, 음식 먹기, 몬스터 처치, 바이옴 방문이 플레이어 파일에 저장됨 |
| LuminaTutorial | 1.2.0 | 통과 | 통과 | 처음 접속 시 로고 위 착지 안내, 복도 시작, 문제 6개 풀기(틀리면 되돌아감), 완료 기록. 두 번째 접속은 안내 생략, 완료한 플레이어는 튜토리얼 없음, 첫 진행 중 `/tutorial skip` 거부 |
| LuminaMinigames | 1.1.4-city-plaza | 통과 | 미지원 | 경기장 설정 명령 전체, 메뉴 2개, 일반 플레이어 설정 거부. 봇 2명으로 장애물 달리기(완주 순위)와 용암 스플리프(이탈 탈락, 최후 생존자) 경기를 끝까지 진행. 경기 중 바꾼 바닥 블록이 경기 후 원래대로 복구됨. Folia는 `folia-supported`가 없어 서버가 불러오지 않는다 (Paper 전용) |
| LuminaDurabilitySync | 1.0.0 | 부분 | 부분 | floodgate 없이 켜지고 경고를 남긴 뒤 자바 플레이어에게 아무것도 하지 않는 것만 확인. 베드락 플레이어가 필요한 실제 동작은 시험하지 못했다 |

시험 중 고친 문제

- LuminaMinigames: `dedicated-world` 설정과 상관없이 월드 이름이 `minigames`가 아니면 꺼지던 문제를 고쳤다. 이제 설정한 월드를 쓰고, 그 월드가 없으면 다른 월드로 넘어가지 않고 꺼진다.
- LuminaTutorial: 안내 카드 이미지(`cards/`)와 로고 이미지가 빠져 있어 켜지지 않았다. 이미지를 넣고 빌드 스크립트가 `resources/` 하위 폴더도 복사하도록 고쳤다. 로고는 `resources/lumina-logo.png`를 바꾸면 된다.

시험 환경에서 생긴 일 (플러그인 문제 아님)

- 평지 월드 설정 때문에 서버 시작 때 `No key layers in MapLike[{}]` 오류가 한 줄 나온다. 플러그인 없이도 나온다.
- Folia 콘솔에서 `execute if block`을 실행하면 서버 쪽 오류가 난다. Folia에서는 플레이어 명령으로 블록을 확인했다.
- Folia에서 시험용 봇의 근접 공격이 맞지 않아, 몬스터 처치는 `damage ... by <플레이어>` 명령으로 확인했다.
## 배포

- `v1.2.0`처럼 `v*.*.*` 형식의 태그를 푸시하면 `.github/workflows/release.yml`이 모든 플러그인을 빌드하고 JAR을 GitHub Release에 첨부한다. `.github/release-notes/<태그>.md`가 있으면 릴리스 노트로 쓰고, 없으면 커밋 목록으로 만든다.
- Actions 탭에서 `release`를 수동 실행하면 빌드만 하고 JAR은 workflow artifact로 남긴다.
- 첫 배포 v1.0.0은 2026-12-20 12:00(KST)에 `scheduled-release.yml`이 한 번 만든다. 그날이 아니거나 v1.0.0 태그가 이미 있으면 아무것도 하지 않는다.
- 워크플로는 GitHub 기본 `GITHUB_TOKEN`만 쓰고 다른 비밀값은 쓰지 않는다.

## 문의

이 저장소에 없는 BADM 모델이나 익명화 데이터가 필요하면 parkjaeh0918@gmail.com으로 연락한다. 요청 내용을 검토해 제공 여부를 정한다.

## 라이선스

MIT. `LICENSE` 참고.
