-- 탈퇴 OTP 발급(MB-D046). 회원 단위 발급 제한·24시간 실패 한도는 로그인 OTP와 같은 키를 쓴다(MB-D017 합산).
-- KEYS[1] = auth:wotp:member:{id}            (탈퇴 OTP HASH, 회원당 하나)
-- KEYS[2] = auth:otp:member:{id}:last-issued (60초 발급 간격, 로그인과 공유)
-- KEYS[3] = auth:otp:member:{id}:issue:1h, KEYS[4] = auth:otp:member:{id}:issue:24h (로그인과 공유)
-- KEYS[5] = auth:otp:member:{id}:fail:24h    (로그인과 공유)
-- ARGV[1] = issueId, ARGV[2] = memberId, ARGV[3] = sid, ARGV[4] = otpHmac, ARGV[5] = keyId, ARGV[6] = otpExpiresAt(ms)
-- ARGV[7] = 발급 간격(ms), ARGV[8] = 시간당 최대, ARGV[9] = 24시간 최대, ARGV[10] = 24시간 실패 최대
-- ARGV[11] = 1시간(ms), ARGV[12] = 24시간(ms)
-- 새 OTP는 confirmed=0: 메일 발송 성공이 확인되기 전에는 검증할 수 없다(withdrawal_otp_settle.lua의 CONFIRM).
-- 반환: {1, 0} 발급 / {-1, ms} 간격 / {-2, ms} 발급 수 / {-3, ms} 실패 합산 / {-8, 0} 자료형 오류(아무것도 쓰지 않음)
-- 모든 검사를 쓰기 전에 끝낸다. 이전 탈퇴 OTP는 새 발급이 대체한다.
local function pttl(key)
    local ttl = redis.call('PTTL', key)
    if ttl < 0 then return 0 end
    return ttl
end
local function count(key)
    return tonumber(redis.call('GET', key) or '0')
end
local function incr(key, ttl)
    if redis.call('INCR', key) == 1 then
        redis.call('PEXPIRE', key, ttl)
    end
end

local current = redis.call('TYPE', KEYS[1])['ok']
if current ~= 'none' and current ~= 'hash' then
    return {-8, 0}
end
if redis.call('EXISTS', KEYS[2]) == 1 then
    return {-1, pttl(KEYS[2])}
end
if count(KEYS[5]) >= tonumber(ARGV[10]) then
    return {-3, pttl(KEYS[5])}
end
if count(KEYS[3]) >= tonumber(ARGV[8]) then
    return {-2, pttl(KEYS[3])}
end
if count(KEYS[4]) >= tonumber(ARGV[9]) then
    return {-2, pttl(KEYS[4])}
end

incr(KEYS[3], ARGV[11])
incr(KEYS[4], ARGV[12])
redis.call('SET', KEYS[2], '1', 'PX', ARGV[7])
redis.call('DEL', KEYS[1])
redis.call('HSET', KEYS[1], 'memberId', ARGV[2], 'issueId', ARGV[1], 'sid', ARGV[3], 'otpHmac', ARGV[4],
        'keyId', ARGV[5], 'attempts', '0', 'otpExpiresAt', ARGV[6], 'confirmed', '0')
redis.call('PEXPIREAT', KEYS[1], ARGV[6])
return {1, 0}
