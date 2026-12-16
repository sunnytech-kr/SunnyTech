# SunnyTech 로컬 MySQL

Docker Compose가 MySQL 8.4와 `sunnytech` 데이터베이스를 준비한다. API가 시작될 때 Flyway가 [버전별 SQL](../../backend/api/src/main/resources/db/migration)을 순서대로 적용하고 `flyway_schema_history`에 기록한다. 수집 배치는 API의 마이그레이션이 끝난 후 실행한다.

## 새 DB 시작

1. `backend/.env`에 접속 정보를 설정한다. 기존 공공데이터 키와 배치 설정은 유지한다. 비밀번호는 각자 `openssl rand -hex 24`로 생성한다.

   ```dotenv
   SPRING_DATASOURCE_URL='jdbc:mysql://localhost:3306/sunnytech'
   SPRING_DATASOURCE_USERNAME=sunnytech
   SPRING_DATASOURCE_PASSWORD=<생성한 비밀번호>
   ```

   3306을 이미 사용 중이면 `MYSQL_PORT=3307`을 추가하고 JDBC URL도 3307로 맞춘다.

2. 저장소 루트에서 DB를 시작한다.

   ```sh
   docker compose --env-file backend/.env up -d --wait mysql
   ```

3. 호스트에서 API를 시작한다. 빈 DB에는 V1부터 적용된다.

   ```sh
   cd backend
   set -a
   . ./.env
   set +a
   ./gradlew :api:bootRun
   ```

4. 저장소 루트에서 적용 이력을 확인한다.

   ```sh
   docker compose --env-file backend/.env exec mysql sh -c 'MYSQL_PWD="$MYSQL_PASSWORD" mysql -u "$MYSQL_USER" "$MYSQL_DATABASE" -e "SELECT installed_rank, version, type, success FROM flyway_schema_history ORDER BY installed_rank"'
   ```

## 발전량이 이미 들어 있는 DB의 최초 전환

기존 Compose 볼륨에 테이블이 있고 Flyway 이력이 없으면 기본 설정에서 API 시작이 중단된다. 팀원마다 자신의 DB에서 한 번만 아래 순서로 전환한다.

1. API와 배치를 중지하고 기존 MySQL을 시작한다. `backend/.env`의 JDBC URL이 이 Compose의 포트와 `sunnytech` 스키마를 가리키는지 확인한다. 기존 데이터와 스키마를 백업한다. 아래 예시는 저장소 밖에 새 백업 파일을 만든다.

   ```sh
   docker compose --env-file backend/.env up -d --wait mysql
   backup=$(mktemp "${TMPDIR:-/tmp}/sunnytech-before-flyway.XXXXXXXX")
   docker compose --env-file backend/.env exec -T mysql sh -ec 'MYSQL_PWD="$MYSQL_PASSWORD" mysqldump -u "$MYSQL_USER" --single-transaction --no-tablespaces --set-gtid-purged=OFF "$MYSQL_DATABASE"' > "$backup"
   ```

2. 저장소 루트에서 기존 DB의 테이블 정의를 V1과 비교한다.

   ```sh
   ./infra/mysql/check-v1.sh
   ```

   스크립트는 별도의 임시 MySQL 8.4에 V1을 적용해 두 스키마의 DDL을 비교한다. 데이터 행에 따라 달라지는 AUTO_INCREMENT 카운터와 Spring Batch 메타데이터 테이블은 비교에서 제외한다. 차이가 출력되면 내용을 검토하고 기존 스키마를 맞춘 뒤 다시 비교한다.

3. 비교가 통과하면 다음 명령으로 웹 서버 없이 **최초 한 번만** 마이그레이션한다. Flyway가 기존 스키마를 V1으로 기록하고 V2부터 미적용 SQL을 실행한다.

   ```sh
   cd backend
   set -a
   . ./.env
   set +a
   ./gradlew :api:bootRun --args='--spring.main.web-application-type=none --spring.flyway.baseline-on-migrate=true --spring.flyway.baseline-version=1'
   ```

4. 위의 이력 조회 명령으로 V1의 `type=BASELINE`, `success=1`을 확인한다. 다음 실행부터는 일반 `./gradlew :api:bootRun`을 사용한다. Compose를 내렸다 올려도 같은 볼륨의 데이터와 이력은 유지된다.

## 다음 스키마 변경

[마이그레이션 디렉터리](../../backend/api/src/main/resources/db/migration)에 다음 버전의 파일을 추가한다. 예를 들어 V1 다음 변경은 `V2__add_plant_column.sql`에 `ALTER TABLE`을 작성해 커밋한다. 이미 적용된 파일은 체크섬 검증 대상이므로 후속 변경은 새 버전에 작성한다. 팀원이 변경을 받아 API를 시작하면 자신의 DB에 미적용 버전만 적용된다.
