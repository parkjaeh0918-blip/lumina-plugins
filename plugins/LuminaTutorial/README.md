# LuminaTutorial 1.2.0

처음 접속한 플레이어에게 하늘 위 복도에서 서버 이용 방법을 안내한다. 한 번 본 플레이어는 다시 보내지 않는다.

- 서버: Paper, Folia, Minecraft 26.1.x
- 필요 플러그인: 없음
- 명령어: /tutorial

## 설정

`resources/config.yml`이 예시 설정이다. 첫 실행 때 `plugins/LuminaTutorial/config.yml`로 복사된다.

- `enabled`: 새 플레이어를 튜토리얼로 보낼지
- `world`, `y`: 튜토리얼 복도를 만들 월드와 높이
- `intro`: 첫 접속 연출 위치와 시간
- `remove-market`: 루미나 전용 정리 기능. 다른 서버는 `false`로 둔다

## 빌드

저장소 최상위 README의 빌드 방법을 따른다. 이 플러그인만 빌드하려면 `./build.ps1 -Only LuminaTutorial` 또는 `./build.sh libs LuminaTutorial`을 실행한다.

## 라이선스

MIT. 저장소 최상위의 `LICENSE` 참고.
