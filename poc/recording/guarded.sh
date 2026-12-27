#!/bin/sh
# 감시 신호가 오는 동안에만 녹화기를 실행한다: guarded.sh <신호 파일> <한계 초> <명령...>
# 신호는 guard.py --serve가 디스크를 확인할 때마다 바꿔 쓴다. 감시기가 죽거나 멈추면 신호도 끊겨 녹화기가 스스로 멈춘다.
# 시각이 아니라 내용의 변화를 본다(호스트와 컨테이너의 시계 차이, 지난 실행의 파일에 속지 않는다).
beat=$1
limit=$2
shift 2
pid=
read_beat() { cat "$beat" 2>/dev/null; }

last=$(read_beat)
silent=0
while :; do
  now=$(read_beat)
  if [ -n "$now" ] && [ "$now" != "$last" ]; then
    last=$now
    silent=0
    if [ -z "$pid" ]; then
      "$@" &
      pid=$!
      trap 'kill -TERM "$pid" 2>/dev/null' TERM INT
    fi
  fi
  if [ -n "$pid" ] && ! kill -0 "$pid" 2>/dev/null; then
    wait "$pid"
    exit $?
  fi
  if [ "$silent" -ge "$limit" ]; then
    echo "[guarded] ${limit}초 동안 감시 신호가 없어 녹화기를 멈춘다. scripts/guard.py --serve로 실행한다." >&2
    if [ -n "$pid" ]; then
      kill -TERM "$pid"
      waited=0
      while kill -0 "$pid" 2>/dev/null && [ "$waited" -lt 10 ]; do
        sleep 1 &
        wait $!
        waited=$((waited + 1))
      done
      kill -KILL "$pid" 2>/dev/null
      wait "$pid"
    fi
    exit 1
  fi
  sleep 1 &
  wait $!
  silent=$((silent + 1))
done
