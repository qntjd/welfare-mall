# 증거 폴더 안내

- 이 폴더 바로 아래의 `*.txt`: H2(기본 프로필)에서 `./gradlew test` 로 생성한 결과입니다. `baseline-*.txt` 는 `baselineTest`(NAIVE 모드)의 결과입니다.
- `mysql/`: 같은 테스트를 `SPRING_PROFILES_ACTIVE=mysql`(MySQL 8.4.13, 물리 FK 7개 적용)로 4회 실행한 중 마지막 실행의 결과입니다 (2026-12-19).
- `fk-*.txt`: 바로 아래는 H2, `mysql/` 안은 MySQL 의 거절 메시지(`cause=`)입니다. DB 가 달라 문구가 다릅니다.
- `sql-log-orderflow.txt`(H2) / `sql-log-orderflow-mysql.txt`(MySQL): `OrderFlowTest` 의 SQL 로그입니다. 로컬 경로는 `<user>` 로 가렸습니다.
- `mysql-explain.txt`, `mysql-lock-wait.png`: 실행 계획과 락 대기 실험입니다 (해석과 한계는 `docs/sql-notes.md`).
- `recovery-pending-concurrent.txt`: PENDING 복구 배치 4개를 동시에 실행한 결과입니다. 바로 아래는 H2, `mysql/` 안은 MySQL 8.4.13 입니다.