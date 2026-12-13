# 리팩터링 전후 동작 비교 리포트

> [영문 원본](sample-report.md)의 한국어 예시입니다. CLI v0.1.0은 리포트를 영어로 생성합니다. 아래 커밋 ID와 케이스는 데모용입니다.

**일치 2건 · 차이 1건 · 판정 불가 0건**

- 변경 전 커밋(입력값): aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa
- 변경 후 커밋(입력값): bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb
- 테스트 데이터 이름(입력값): synthetic-reservations-v1
- 케이스 파일 SHA-256: ffa54f3c705bd8e09e54b1c831ecfccd266c7a5a63d2722a331f502aa9a16945
- 변경 전 기록 SHA-256: 59d4b4b259b91ba56b494337289ceb235e33c3353c764ba6f1be82350975d08f
- 도구 버전: 0.1.0 · 비교 시각: 2026-12-12T14:27:42.433681886Z

## populated — 일치 (MATCH)

## empty — 차이 발견 (DIFF)
- /items: 타입이 바뀜 (ARRAY → NULL)

## missing — 일치 (MATCH)

목록에 있는 케이스만 비교했습니다. 리포트에는 응답 값이 포함되지 않지만, 필드 이름에 민감한 정보가 없는지 공유 전에 확인하세요.
