-- "내 질환" 기능 삭제 (현 2026-12-14): 등록 질환 코드(암호화된 {"codes":[…]})를 서버에서 지운다.
-- 앱은 더 이상 질환을 보내지 않고, 서버는 PUT /v1/me/conditions를 받기만 하고 저장하지 않는다(옛 앱 호환).
-- 번호 0005: 0004는 아직 합쳐지지 않은 가족 공유 브랜치(0004_family_sharing.sql)가 쓴다. 두 파일은 서로 다른 표만
-- 다루므로 어느 쪽이 먼저 적용돼도 된다.
-- 적용 순서: 이 마이그레이션은 user_conditions를 읽지 않는 Worker 코드를 배포한 뒤에 적용한다(옛 코드는 이 표가
-- 없으면 GET /v1/sync/records와 탈퇴가 실패한다).

DROP TABLE IF EXISTS user_conditions;
