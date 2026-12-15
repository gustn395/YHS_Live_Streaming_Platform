-- 회원 단위 전송 제한: 슬라이딩 창 로그(CH-D025 (2)·(3)).
-- KEYS[1] = chat:send-rate:{memberId}
-- ARGV[1] = 이번 시도 ID(서버가 만든 UUID, ZSET 항목 값)
-- ARGV[2] = 짧은 창 한도, ARGV[3] = 짧은 창 길이(µs)
-- ARGV[4] = 긴 창 한도,   ARGV[5] = 긴 창 길이(µs)
-- ARGV[6] = 허용 때 키 TTL(ms, 긴 창을 올린 값)
-- ARGV[7] = 고정 시각(µs). 운영 어댑터는 항상 빈 문자열을 보내 Redis TIME을 쓴다. 테스트의 스크립트 직접 실행만 값을 넣는다(④ DQ1)
-- 반환: {1, 기록 뒤 항목 수} 허용 / {0, 항목 수} 거부
--
-- 창 구간은 (now - window, now]다. 점수가 now - window 이하인 항목은 창 밖이다.
-- 점수는 Unix 마이크로초(약 1.8e15)이고 double이 정수를 정확히 나타내는 2^53 안이다. Lua 5.1의 tostring은 유효숫자 14자리라
-- 이 크기의 수를 지수 표기로 바꿔 정밀도를 잃으므로 Redis에 넘길 때는 '%.0f'로 정수 문자열을 만든다.
-- 거부한 시도는 만료 항목 제거만 하고 기록·TTL 연장을 하지 않는다. 허용 때만 기록하므로 항목 수는 긴 창 한도를 넘지 않는다.
local function integer(n)
    return string.format('%.0f', n)
end

local now
if ARGV[7] ~= '' then
    now = tonumber(ARGV[7])
else
    local time = redis.call('TIME')
    now = tonumber(time[1]) * 1000000 + tonumber(time[2])
end

redis.call('ZREMRANGEBYSCORE', KEYS[1], '-inf', integer(now - tonumber(ARGV[5])))
local longCount = redis.call('ZCARD', KEYS[1])
local shortCount = redis.call('ZCOUNT', KEYS[1], '(' .. integer(now - tonumber(ARGV[3])), '+inf')
if shortCount >= tonumber(ARGV[2]) or longCount >= tonumber(ARGV[4]) then
    return {0, longCount}
end

redis.call('ZADD', KEYS[1], integer(now), ARGV[1])
redis.call('PEXPIRE', KEYS[1], ARGV[6])
return {1, longCount + 1}
