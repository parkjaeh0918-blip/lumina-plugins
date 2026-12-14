# LuminaMinigames 1.1.4-city-plaza

미니게임 서버에서 용암 스플리프, 장애물 달리기, 블록 숨바꼭질, 모루 피하기를 진행한다. 대기실, 카운트다운, 경기, 경기장 초기화를 처리한다. `dedicated-world`에 적은 이름의 월드가 없으면 켜지지 않는다. 서버 이동은 플러그인 메시지 채널 `ROUTE_CHANNEL`(기본 `myserver:route`)로 프록시에 요청하므로 쓰는 프록시 플러그인에 맞게 고친다.

- 서버: Paper, Minecraft 26.1.x
- 필요 플러그인: 없음 (floodgate 선택)
- 명령어: /miniservermenu, /minigame

## 설정

`resources/config.yml`이 예시 설정이다. 첫 실행 때 `plugins/LuminaMinigames/config.yml`로 복사된다.

- `dedicated-world`: 미니게임 전용 월드 이름
- `return-server`: 게임이 끝나면 돌아갈 서버 이름
- `max-players`, `countdown-seconds`, `round-seconds`: 인원과 시간
- `arenas`: 경기장은 게임 안에서 `/minigame` 명령으로 등록한다

## 빌드

저장소 최상위 README의 빌드 방법을 따른다. 이 플러그인만 빌드하려면 `./build.ps1 -Only LuminaMinigames` 또는 `./build.sh libs LuminaMinigames`을 실행한다.

## 라이선스

MIT. 저장소 최상위의 `LICENSE` 참고.
