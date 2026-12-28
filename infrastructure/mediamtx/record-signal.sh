#!/bin/sh
# MediaMTX 녹화 Hook 전송 스크립트(RC-D015·RC-D028). mediamtx.yml의 runOnRecordSegmentCreate·runOnRecordSegmentComplete가 컨테이너
# 안(BusyBox)에서 실행한다. 재전송 규칙은 publish-signal.sh와 같다.
# 사용법: record-signal.sh create|complete
# - 환경변수: RECORDING_SIGNAL_URL(비밀 포함, compose.yml), MTX_PATH·MTX_SEGMENT_PATH·MTX_SEGMENT_DURATION(MediaMTX가 넣음)
# - 연결 실패·Timeout·5xx만 2초 간격으로 다시 보낸다(최대 10회, 시도마다 5초 제한 → 최대 약 68초). 4xx는 멈춘다.
# - 끝내 전하지 못해도 Backend의 10초 검사가 폴더에서 파일을 찾는다. 주소·비밀·파일 경로·응답 원문은 출력하지 않는다.
EVENT=$1
MAX_ATTEMPTS=10
INTERVAL=2
REQUEST_TIMEOUT=5

BODY="event=$EVENT&path=$MTX_PATH&segmentPath=$MTX_SEGMENT_PATH&duration=$MTX_SEGMENT_DURATION"
attempt=1
while :; do
  # BusyBox wget은 HTTP 오류와 연결 실패를 모두 종료 코드 1로 알려서 오류 메시지의 상태 코드로 구분한다.
  if error=$(timeout "$REQUEST_TIMEOUT" wget -q -O /dev/null --post-data "$BODY" "$RECORDING_SIGNAL_URL" 2>&1); then
    echo "record-signal: event=$EVENT attempt=$attempt result=ok"
    exit 0
  fi
  case $error in
    *"HTTP/1."?" 4"??*)
      echo "record-signal: event=$EVENT attempt=$attempt result=rejected"
      exit 1 ;;
  esac
  if [ "$attempt" -ge "$MAX_ATTEMPTS" ]; then
    echo "record-signal: event=$EVENT attempt=$attempt result=gave-up"
    exit 1
  fi
  attempt=$((attempt + 1))
  sleep "$INTERVAL"
done
