# DEV-126 운영 기동 과정 기록

운영 앱이 뜨는 데 걸리는 시간이 어디서 쓰이는지 보기 위한 배포 설정이다.
기동 요약은 매 배포마다 남고, JFR 기록은 필요할 때만 켠다.

## 매 배포마다 남는 것

`Production Deploy`의 `Deploy via SSH` 단계 로그에서 `Deployment ready` 다음에 출력된다.

- `[Startup timeline]`: 기동 단계 로그의 시각. 이웃한 줄의 시각 차이가 그 구간에 걸린 시간이다.
- `[Startup CPU seconds by thread]`: 스레드별 누적 CPU 시간(초) 상위 12개. `C2 CompilerThre`,
  `C1 CompilerThre`는 JIT 컴파일, `java`는 앱 기동을 수행하는 메인 스레드다.

고정된 기동 문구와 스레드 이름만 출력한다. 요청 내용이나 접속 정보는 포함하지 않는다.

## JFR 기록 켜기

1. 저장소 Settings → Secrets and variables → Actions → Variables에서 `STARTUP_PROFILING`을 `on`으로 설정한다.
2. 운영 배포를 실행한다. 앱이 시작되면 300초 동안 기록하고 컨테이너 안 `/tmp/startup.jfr`에 저장한다.
3. 확인이 끝나면 `STARTUP_PROFILING`을 `off`로 되돌린다. 값이 없으면 `off`로 동작한다.

기록은 다음 배포로 컨테이너가 교체되면 함께 사라진다.

## 기록 보기

운영 서버에서 기록이 끝난 뒤(시작 후 300초) 실행한다.

```bash
docker exec mju-graduate-server jfr summary /tmp/startup.jfr
docker exec mju-graduate-server jfr print --events jdk.Compilation /tmp/startup.jfr | head -60
```

파일을 꺼내 JDK Mission Control로 열 수도 있다.

```bash
docker cp mju-graduate-server:/tmp/startup.jfr .
```

## 주의

- JFR은 기본 설정에서 환경 변수와 시스템 속성을 기록한다. 운영 앱은 DB 비밀번호와 JWT 비밀 키를
  환경 변수로 받으므로 `jdk.InitialEnvironmentVariable`, `jdk.InitialSystemProperty`, `jdk.SystemProcess`
  이벤트를 끄고 기록한다. 그래도 기록 파일은 저장소, 이슈, 외부 서비스에 올리지 않는다.
- 기록 자체가 CPU와 메모리를 사용한다. 운영 서버는 보장 CPU가 작아 기동이 조금 더 느려질 수 있으므로
  원인 분석이 필요한 배포에만 켠다.
- 스레드별 CPU 시간은 시작부터의 누적값이다. 배포 직후의 값이 기동 중 사용량을 나타낸다.
