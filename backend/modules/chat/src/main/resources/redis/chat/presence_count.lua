-- 만료되지 않은 접속 기록 수(CH-D045). 만료 시각이 현재 시각과 같으면 세지 않는다. 쓰기는 하지 않는다.
-- KEYS[1] = chat:presence:{broadcastId}
-- ARGV[1] = 고정 시각(ms). 운영 어댑터는 항상 빈 문자열을 보내 Redis TIME을 쓴다. 테스트의 스크립트 직접 실행만 값을 넣는다
local now = ARGV[1]
if now == '' then
    local time = redis.call('TIME')
    now = string.format('%.0f', tonumber(time[1]) * 1000 + math.floor(tonumber(time[2]) / 1000))
end
return redis.call('ZCOUNT', KEYS[1], '(' .. now, '+inf')
