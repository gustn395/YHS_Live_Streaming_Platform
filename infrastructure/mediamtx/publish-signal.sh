#!/bin/sh
# MediaMTX Hook 전송 스크립트(ST-D026). mediamtx.yml의 runOnAvailable·runOnUnavailable이 컨테이너 안(BusyBox)에서 실행한다.
# 사용법: publish-signal.sh available|unavailable
# - 환경변수: STREAMING_SIGNAL_URL(비밀 포함, compose.yml), MTX_SOURCE_TYPE·MTX_SOURCE_ID·MTX_PATH(MediaMTX가 넣음)
# - 연결 실패·Timeout·5xx만 2초 간격으로 다시 보낸다(최대 10회, 시도마다 5초 제한 → 최대 약 68초). 4xx는 다시 보내도 풀리지 않아 멈춘다.
# - 주소·비밀·응답 원문은 출력하지 않는다.
EVENT=$1
MAX_ATTEMPTS=10
INTERVAL=2
REQUEST_TIMEOUT=5

# 송출이 끊기면 MediaMTX는 실행 중인 시작 Hook의 프로세스 그룹에 SIGINT를 보낸다. 남은 재전송을 마치려고 시작 신호만 무시한다.
# TERM·KILL은 그대로 받는다. 그때 잃은 신호는 대사(ST-BE-09)가 보완한다.
[ "$EVENT" = available ] && trap '' INT

BODY="event=$EVENT&sourceType=$MTX_SOURCE_TYPE&sourceId=$MTX_SOURCE_ID&path=$MTX_PATH"
attempt=1
while :; do
  # BusyBox wget은 HTTP 오류와 연결 실패를 모두 종료 코드 1로 알려서 오류 메시지의 상태 코드로 구분한다.
  if error=$(timeout "$REQUEST_TIMEOUT" wget -q -O /dev/null --post-data "$BODY" "$STREAMING_SIGNAL_URL" 2>&1); then
    echo "publish-signal: event=$EVENT attempt=$attempt result=ok"
    exit 0
  fi
  case $error in
    *"HTTP/1."?" 4"??*)
      echo "publish-signal: event=$EVENT attempt=$attempt result=rejected"
      exit 1 ;;
  esac
  if [ "$attempt" -ge "$MAX_ATTEMPTS" ]; then
    echo "publish-signal: event=$EVENT attempt=$attempt result=gave-up"
    exit 1
  fi
  attempt=$((attempt + 1))
  sleep "$INTERVAL"
done
