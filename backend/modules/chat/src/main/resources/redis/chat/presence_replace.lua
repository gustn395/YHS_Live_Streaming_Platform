-- 방송 하나의 접속 기록을 현재 연결로 통째로 바꾼다(CH-D045).
-- KEYS[1] = chat:presence:{broadcastId}
-- ARGV[1] = 만료 시간(ms)
-- ARGV[2] = 고정 시각(ms). 운영 어댑터는 항상 빈 문자열을 보내 Redis TIME을 쓴다. 테스트의 스크립트 직접 실행만 값을 넣는다
-- ARGV[3..] = 연결 ID. 없으면 키를 지운다
-- 반환: 기록한 연결 수
--
-- Redis는 스크립트가 중간에 실패해도 앞선 쓰기를 되돌리지 않는다. 그래서 입력을 모두 확인한 뒤에 기존 키를 지운다.
-- 점수(만료 시각 ms)는 double이 정수를 정확히 나타내는 2^53 안이다. tostring은 큰 수를 지수로 바꾸므로 '%.0f'로 쓴다.
local function positiveInteger(value)
    if not string.match(value, '^[1-9]%d*$') or #value > 15 then
        return nil
    end
    return tonumber(value)
end

local ttl = positiveInteger(ARGV[1])
if not ttl then
    return redis.error_reply('ERR invalid ttl')
end
local now
if ARGV[2] ~= '' then
    now = positiveInteger(ARGV[2])
    if not now then
        return redis.error_reply('ERR invalid time')
    end
else
    local time = redis.call('TIME')
    now = tonumber(time[1]) * 1000 + math.floor(tonumber(time[2]) / 1000)
end
for i = 3, #ARGV do
    if ARGV[i] == '' then
        return redis.error_reply('ERR invalid connection id')
    end
end

redis.call('DEL', KEYS[1])
local count = #ARGV - 2
if count == 0 then
    return 0
end

local expiresAt = string.format('%.0f', now + ttl)
local batch = 1000 -- unpack으로 한 번에 넘길 수 있는 인자 수에 한도가 있다
for first = 3, #ARGV, batch do
    local entries = {}
    for i = first, math.min(first + batch - 1, #ARGV) do
        entries[#entries + 1] = expiresAt
        entries[#entries + 1] = ARGV[i]
    end
    redis.call('ZADD', KEYS[1], unpack(entries))
end
redis.call('PEXPIRE', KEYS[1], ARGV[1])
return count
