#!/bin/sh
# 녹화 Hook이 받은 값을 한 줄로 남긴다. 제품의 Hook 보안(RC-D015)은 RC-BE-03 범위다.
echo "$(date -u +%Y-%m-%dT%H:%M:%SZ) $1 path=$MTX_PATH file=$MTX_SEGMENT_PATH duration=${MTX_SEGMENT_DURATION:-}" >> /hooks/hooks.log
