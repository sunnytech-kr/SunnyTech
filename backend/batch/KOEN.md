# 남동발전 하루치 태양광 발전실적 수집

[공공데이터포털 API 15119505](https://www.data.go.kr/data/15119505/openapi.do)의 활용 승인을 받은 뒤 인코딩 또는 디코딩 인증키를 로컬 환경 변수 `KOEN_SERVICE_KEY`에 설정한다. 키는 커맨드라인 인수나 저장소에 넣지 않는다.

저장소 루트에서 `docker compose --env-file backend/.env up -d --wait mysql`로 MySQL을 시작한 뒤 수집 대상 발전소를 `plant`에 등록한다. 새 볼륨의 스키마는 `infra/mysql/init/001-schema.sql`에서 생성된다. 발전소의 원천 코드는 KOEN, 외부 ID는 실제 응답의 `ippt:hogi` 조합이다. 같은 이름의 호기들이 있으므로 이름으로 매칭하지 않는다. Spring JDBC 접속 설정은 `SPRING_DATASOURCE_URL`, `SPRING_DATASOURCE_USERNAME`, `SPRING_DATASOURCE_PASSWORD`를 사용한다.

원천의 01~24시를 한국시간 각 구간의 종료 시각으로 해석한다. DB의 `hour_at`에는 한국시간 구간 시작 시각을 저장한다. 예를 들어 24시 값은 조회일 23:00부터 다음 날 00:00까지다. 첫 실적 적재 전 제공기관의 시간 기준과 단위를 조회 화면·다운로드 자료와 대조한다. 원천 단위가 확인된 경우에만 `kWh` 또는 `MWh`를 지정한다. API의 JSON null은 결측이며 숫자 0은 관측된 무발전이다.

아래는 확인된 발전소 ID와 코드를 대입해 backend 디렉터리에서 실행하는 예시다.

```sh
./gradlew :batch:bootRun --args="--koen.import.enabled=true --koen.date=2026-11-30 --koen.plant-id=$PLANT_ID --koen.plant-code=$KOEN_PLANT_CODE --koen.unit-code=$KOEN_UNIT_CODE --koen.source-unit=$KOEN_SOURCE_UNIT"
```

하루에 해당하는 모든 응답 페이지를 확인한 뒤 일치하는 호기의 24개 슬롯을 한 번에 저장한다. 수집 결과는 `operation_log`에 기록하고 발전량은 발전소·시간별로 `generation_hourly`에 저장한다. 같은 값은 건너뛰며 수정된 값은 해당 시간 행에 반영한다. 승인 키는 API 실호출에만 필요하다.
