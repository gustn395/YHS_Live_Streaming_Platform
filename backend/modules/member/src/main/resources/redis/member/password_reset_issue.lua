-- 비밀번호 재설정 토큰 발급(MB-D034 ②).
-- KEYS[1] = auth:pwreset:member:{id}:current, KEYS[2] = :last-issued, KEYS[3] = :issue:1h, KEYS[4] = :issue:24h
-- KEYS[5] = auth:pwreset:{새 토큰 해시}
-- ARGV[1] = memberId, ARGV[2] = 새 토큰 해시, ARGV[3] = 토큰 TTL(ms), ARGV[4] = 발급 간격(ms), ARGV[5] = 1시간 최대,
-- ARGV[6] = 24시간 최대, ARGV[7] = 1시간(ms), ARGV[8] = 24시간(ms), ARGV[9] = 토큰 키 접두사(auth:pwreset:)
-- 반환: 1 발급, 0 회원 단위 제한(아무것도 쓰지 않음), -2 자료형 오류·새 키 충돌(아무것도 쓰지 않음)
-- 모든 확인을 쓰기 전에 끝낸다. 쓰기는 이전 토큰 삭제 → 새 토큰 → 포인터 순서라 중간에 멈춰도 유효한 토큰이 둘이 되지 않는다.
local function count(key)
    return tonumber(redis.call('GET', key) or '0')
end
local function incr(key, ttl)
    if redis.call('INCR', key) == 1 then
        redis.call('PEXPIRE', key, ttl)
    end
end

for i = 1, 4 do
    local t = redis.call('TYPE', KEYS[i])['ok']
    if t ~= 'none' and t ~= 'string' then
        return -2
    end
end
if redis.call('EXISTS', KEYS[5]) == 1 then
    return -2
end
if redis.call('EXISTS', KEYS[2]) == 1 or count(KEYS[3]) >= tonumber(ARGV[5])
        or count(KEYS[4]) >= tonumber(ARGV[6]) then
    return 0
end

incr(KEYS[3], ARGV[7])
incr(KEYS[4], ARGV[8])
redis.call('SET', KEYS[2], '1', 'PX', ARGV[4])
local previous = redis.call('GET', KEYS[1])
if previous then
    redis.call('DEL', ARGV[9] .. previous)
end
redis.call('HSET', KEYS[5], 'memberId', ARGV[1])
redis.call('PEXPIRE', KEYS[5], ARGV[3])
redis.call('SET', KEYS[1], ARGV[2], 'PX', ARGV[3])
return 1
