# Refactor Parity Kit 사용 가이드

[프로젝트 소개](../README.ko.md) · [한국어 샘플 리포트](../examples/sample-report.ko.md) · [영문 가이드](../README.md#on-a-real-refactor)

## 1. 먼저 데모 실행

이 저장소 루트에서 실행한다. Java 17 이상과 Maven 3.9 이상이 필요하며, Python 3는 이 데모에만 쓴다.

```sh
mvn package
python3 examples/demo.py
```

데모는 자체 로컬 서버와 가짜 데이터를 쓴다. 실제 API를 연결하지 않아도 비어 있던 배열이 `null`로 바뀌는 사례를 확인할 수 있다.

## 2. 내 프로젝트의 비교 범위 정하기

[케이스 파일 예시](../examples/cases.json)를 복사해 **변경 전후에 보존해야 하는 GET 응답만** 적는다. 처음이라면 정상 데이터·빈 데이터·없는 ID처럼 결과가 다른 3개 정도면 충분하다.

```json
{
  "fixture": "synthetic-reservations-v1",
  "cases": [
    {"id": "normal", "path": "/reservations", "expected_status": 200, "ignore": ["/requestId"]},
    {"id": "empty", "path": "/reservations?day=empty", "expected_status": 200},
    {"id": "missing", "path": "/reservations/missing", "expected_status": 404}
  ]
}
```

위 URL은 예시다. 내 서버에 맞게 바꾼다. 정상적으로 404를 반환해야 하는 케이스는 `404`를 예상 상태로 설정한다. `ignore`에는 매 요청 바뀌고 비교 목적과 무관한 **객체 필드**만 JSON Pointer로 지정한다. 배열 순서는 비교 대상이다. 누락이나 타입 변경을 의도적으로 보존해야 하는 항목은 제외하지 않는다.

## 3. 변경 전을 기록하고, 변경 후를 비교하기

같은 테스트 데이터·시간·설정으로 두 버전을 차례로 띄운다. 기록 전에 기준 버전이 실제로 어떤 커밋을 실행하는지 확인한다. CLI는 넘겨준 커밋 SHA의 형식만 확인한다.

아래 명령에서는 `/absolute/path/to/cases.json`과 저장 디렉터리를 실제 경로로 바꾼다. 저장 디렉터리는 새 위치로 정하고, 코딩 에이전트가 작업하는 경로 밖에 둔다.

```sh
JAR="$PWD/target/refactor-parity-kit-0.1.0.jar"
CASES="/absolute/path/to/cases.json"
RUN_DIR="$HOME/parity-runs/first-refactor"
mkdir -p "$RUN_DIR"

# 변경 전 버전을 127.0.0.1:8080에서 구동한 상태
BASE_SHA="$(git -C /path/to/baseline-checkout rev-parse HEAD)"
java -jar "$JAR" capture --base http://127.0.0.1:8080 \
  --cases "$CASES" --commit "$BASE_SHA" --out "$RUN_DIR/baseline.json"

# 8080의 서버를 종료하고 변경 후 버전을 같은 포트와 조건으로 구동
CANDIDATE_SHA="$(git -C /path/to/candidate-checkout rev-parse HEAD)"
java -jar "$JAR" compare --base http://127.0.0.1:8080 \
  --cases "$CASES" --commit "$CANDIDATE_SHA" \
  --baseline "$RUN_DIR/baseline.json" --out "$RUN_DIR/report.md"
```

출력 파일은 덮어쓰지 않는다. 다시 비교할 때는 새 리포트 파일명을 쓴다. 케이스 파일 내용이 바뀌면 변경 전 기록부터 새로 만든다.

## 4. 리포트를 읽고 필요한 부분만 공유하기

| 종료 코드 | 의미 | 다음 확인 |
| --- | --- | --- |
| `0` | 기록 성공 또는 비교 케이스 전부 일치 | 실제로 비교한 항목과 범위를 확인한다. |
| `1` | 차이 발견 | 예를 들어 `/items`가 배열에서 `null`이 됐다면 의도한 계약 변경인지 본다. |
| `2` | 판정 불가 또는 입력 오류 | 서버 상태, 응답 형식, 케이스 파일, 기준 기록을 확인한다. 차이와 판정 불가가 함께 있으면 `2`가 우선한다. |

[한국어 리포트 예시](../examples/sample-report.ko.md)는 실제 결과물의 읽는 법을 보여주는 번역이다. v0.1.0은 Markdown을 영어로 생성한다.

이 도구는 로컬 HTTP의 읽기 전용 JSON GET 응답만 확인한다. 전체 동작·DB 상태·성능이 같다고 보증하지 않는다. 기준 기록에는 응답 값이 들어가므로 합성 데이터를 쓰고 기준 파일은 커밋하지 않는다. 리포트에도 필드 이름은 남으니 공유 전 검토한다.
