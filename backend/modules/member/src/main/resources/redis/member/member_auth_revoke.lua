-- 회원 단위 인증 상태 정리(MB-D038 정지·해제·역할 변경, MB-D039 모든 기기 로그아웃, MB-D045 탈퇴, MB-D032 색인, MB-D035 ⑤).
-- KEYS[1] = auth:member:{id}:sessions(색인), KEYS[2] = auth:otp:member:{id}:current(OTP 포인터),
-- KEYS[3] = auth:pwreset:member:{id}:current(재설정 토큰 포인터), KEYS[4] = auth:wotp:member:{id}(탈퇴 OTP, MB-D046)
-- ARGV[1] = 'DISABLE' | 'ENABLE' | 'ROLE' | 'LOGOUT_ALL' | 'WITHDRAW', ARGV[2] = memberId
-- ARGV[3] = 세션 키 접두사, ARGV[4] = Refresh 키 접두사, ARGV[5] = OTP Challenge 키 접두사, ARGV[6] = 재설정 토큰 키 접두사
-- 반환: 1 반영, -2 자료형 오류·모르는 작업(아무것도 쓰지 않음)
--
-- 범위: DISABLE = 세션 + OTP + 재설정 + 탈퇴 OTP, ENABLE = OTP + 재설정, ROLE = 세션,
-- LOGOUT_ALL = 세션 + OTP + 탈퇴 OTP, WITHDRAW = 세션 + OTP + 재설정 + 탈퇴 OTP.
-- Lua는 원자적으로 실행되지만 런타임 오류에서 앞선 쓰기를 되돌리지 않는다. 그래서 자료형·작업 확인을 첫 쓰기 전에 모두 끝내고,
-- 쓰기는 중간에 멈춰도 보안이 약해지지 않는 순서로 한다: 세션 폐기 → 색인 정리 → OTP → 재설정 토큰 → 탈퇴 OTP.
-- 세션·Challenge·재설정 토큰은 그 회원 것일 때만 지운다(다른 회원 것은 포인터·색인에서만 뺀다). 이전(USED) Refresh 기록은
-- 지우지 않는다: 연결된 세션이 없어지므로 절대 만료까지 쓸 수 없다(MB-D021, credential_change.lua와 같음).
-- 색인에 든 sid로 세션 키를 만들어 지우므로 단일 Redis(클러스터 아님)를 전제한다.

local function typeOf(key)
    return redis.call('TYPE', key)['ok']
end

local mode = ARGV[1]
local sessionsIn, otpIn, resetIn, withdrawalOtpIn
if mode == 'DISABLE' then
    sessionsIn, otpIn, resetIn, withdrawalOtpIn = true, true, true, true
elseif mode == 'ENABLE' then
    sessionsIn, otpIn, resetIn, withdrawalOtpIn = false, true, true, false
elseif mode == 'ROLE' then
    sessionsIn, otpIn, resetIn, withdrawalOtpIn = true, false, false, false
elseif mode == 'LOGOUT_ALL' then
    sessionsIn, otpIn, resetIn, withdrawalOtpIn = true, true, false, true
elseif mode == 'WITHDRAW' then
    sessionsIn, otpIn, resetIn, withdrawalOtpIn = true, true, true, true
else
    return -2
end

local indexType = typeOf(KEYS[1])
if indexType ~= 'none' and indexType ~= 'set' then
    return -2
end
local otpType = typeOf(KEYS[2])
if otpType ~= 'none' and otpType ~= 'string' then
    return -2
end
local resetType = typeOf(KEYS[3])
if resetType ~= 'none' and resetType ~= 'string' then
    return -2
end
local withdrawalOtpType = typeOf(KEYS[4])
if withdrawalOtpType ~= 'none' and withdrawalOtpType ~= 'hash' then
    return -2
end

if sessionsIn then
    local sids = {}
    if indexType == 'set' then
        sids = redis.call('SMEMBERS', KEYS[1])
    end
    -- 1) 세션 폐기: 세션이 있고 이 회원 것일 때만 세션과 그 세션의 현재 Refresh 키를 지운다
    for _, sid in ipairs(sids) do
        local sessionKey = ARGV[3] .. sid
        if typeOf(sessionKey) == 'hash' then
            local session = redis.call('HMGET', sessionKey, 'memberId', 'refreshHash')
            if session[1] == ARGV[2] then
                redis.call('DEL', sessionKey)
                if session[2] then
                    local refreshKey = ARGV[4] .. session[2]
                    if typeOf(refreshKey) == 'hash' and redis.call('HGET', refreshKey, 'sid') == sid then
                        redis.call('DEL', refreshKey)
                    end
                end
            end
        end
    end
    -- 2) 색인 정리: 모든 sid를 뺀다(만료·다른 회원 sid 포함)
    redis.call('DEL', KEYS[1])
end

local function ownedBy(key)
    return typeOf(key) == 'hash' and redis.call('HGET', key, 'memberId') == ARGV[2]
end

-- 3) OTP 포인터·Challenge(이 회원 것일 때만 Challenge를 지운다)
if otpIn then
    local challenge = redis.call('GET', KEYS[2])
    if challenge and ownedBy(ARGV[5] .. challenge) then
        redis.call('DEL', ARGV[5] .. challenge)
    end
    redis.call('DEL', KEYS[2])
end
-- 4) 재설정 토큰 포인터·토큰(이 회원 것일 때만 토큰을 지운다)
if resetIn then
    local token = redis.call('GET', KEYS[3])
    if token and ownedBy(ARGV[6] .. token) then
        redis.call('DEL', ARGV[6] .. token)
    end
    redis.call('DEL', KEYS[3])
end
-- 5) 탈퇴 OTP(회원 단위 키라 그 회원 것이다)
if withdrawalOtpIn then
    redis.call('DEL', KEYS[4])
end
return 1
