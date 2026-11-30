-- 탈퇴 OTP 검증과 소비(MB-D046).
-- KEYS[1] = auth:wotp:member:{id}, KEYS[2] = auth:otp:member:{id}:fail:24h(로그인과 공유)
-- ARGV[1] = issueId, ARGV[2] = sid, ARGV[3] = 입력값의 HMAC, ARGV[4] = now(ms), ARGV[5] = OTP당 최대 시도
-- ARGV[6] = 24시간 실패 최대, ARGV[7] = 24시간(ms)
-- 반환: {1, 0} 일치(소비) / {0, 0} 무효(없음·다른 발급·다른 sid) / {-3, ms} 24시간 실패 한도
--       {-5, 0} 만료·시도 소진·발송 미확인 / {-6, 남은 시도} 불일치 / {-8, 0} 자료형 오류
-- 실제 값이 틀린 경우만 OTP당 시도와 24시간 실패를 센다(사용자 조건: 무효 접근은 세지 않는다).
local function pttl(key)
    local ttl = redis.call('PTTL', key)
    if ttl < 0 then return 0 end
    return ttl
end

local keyType = redis.call('TYPE', KEYS[1])['ok']
if keyType == 'none' then
    return {0, 0}
end
if keyType ~= 'hash' then
    return {-8, 0}
end
local c = redis.call('HMGET', KEYS[1], 'issueId', 'sid', 'otpHmac', 'attempts', 'otpExpiresAt', 'confirmed')
if c[1] ~= ARGV[1] or c[2] ~= ARGV[2] then
    return {0, 0}
end
if tonumber(redis.call('GET', KEYS[2]) or '0') >= tonumber(ARGV[6]) then
    return {-3, pttl(KEYS[2])}
end
if c[3] == '' or c[6] ~= '1' or tonumber(c[5]) <= tonumber(ARGV[4]) then
    return {-5, 0}
end
if c[3] == ARGV[3] then
    redis.call('DEL', KEYS[1])
    return {1, 0}
end
local attempts = redis.call('HINCRBY', KEYS[1], 'attempts', 1)
if redis.call('INCR', KEYS[2]) == 1 then
    redis.call('PEXPIRE', KEYS[2], ARGV[7])
end
if attempts >= tonumber(ARGV[5]) then
    redis.call('HSET', KEYS[1], 'otpHmac', '')
end
return {-6, math.max(tonumber(ARGV[5]) - attempts, 0)}
