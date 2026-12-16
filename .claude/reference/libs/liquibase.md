# Liquibase — 스키마 변경

## 위치·적용
- `domain/src/main/resources/db/changelog/changes/NNN-설명.sql` + `db.changelog-master.yaml`에 `include` 한 줄 추가(자동 포함 아님).
- `dev` 프로파일에서만 적용. `test`는 Liquibase 꺼짐 + Hibernate `create-drop`이라 엔티티 매핑이 곧 테스트 스키마다.
- 루트 `erdcloud-schema.sql`은 참고용 덤프, 적용 안 됨.

## 이렇게 쓴다
- 형식: 첫 줄 `-- liquibase formatted sql`, `-- changeset yeogong:NNN-설명`, `-- comment:`에 변경 이유.
- 번호는 마지막 파일 다음 번호. 이미 적용된 changeset은 수정하지 않고 새 파일로 고친다.
- 엔티티와 SQL을 같이 바꾼다 — 한쪽만 바꾸면 테스트(엔티티 기준)는 통과하고 dev 배포(SQL 기준)에서 깨진다.
- JDBC 벌크 insert 대상 컬럼의 기본값(`@ColumnDefault`)은 SQL에도 `DEFAULT`로 둔다.
