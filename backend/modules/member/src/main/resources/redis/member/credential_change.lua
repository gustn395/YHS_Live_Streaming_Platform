-- 비밀번호 변경·재설정의 자격 처리(MB-D035 ①⑤, MB-D032, MB-D034).
-- KEYS[1] = auth:member:{id}:sessions(색인), KEYS[2] = auth:otp:member:{id}:current(OTP 포인터),
-- KEYS[3] = auth:pwreset:member:{id}:current(재설정 토큰 포인터),
-- KEYS[4] = change: auth:session:{남길 sid} / reset: auth:pwreset:{제출 토큰 해시}
-- ARGV[1] = 'change' | 'reset', ARGV[2] = memberId, ARGV[3] = change: 남길 sid / reset: 제출 토큰 해시
-- ARGV[4] = 세션 키 접두사, ARGV[5] = Refresh 키 접두사, ARGV[6] = OTP Challenge 키 접두사, ARGV[7] = 재설정 토큰 키 접두사
-- 반환: 1 반영, -1 남길 세션이 없거나 다른 회원·이전 형식(아무것도 쓰지 않음), -3 토큰 무효(아무것도 쓰지 않음),
--       -2 자료형 오류(아무것도 쓰지 않음)
--
-- Lua는 원자적으로 실행되지만 런타임 오류에서 앞선 쓰기를 되돌리지 않는다. 그래서 자료형·소유·존재 확인을 첫 쓰기 전에 모두
-- 끝내고, 쓰기는 중간에 멈춰도 보안이 약해지지 않는 순서로 한다: 세션 폐기 → 색인 정리 → OTP → 재설정 토큰. 호출자는 회원 행
-- 잠금 트랜잭션 안에서 부르고 실패하면 DB를 롤백하므로, 남는 부분 상태는 폐기·삭제뿐이다.
-- 색인에 든 sid로 세션 키를 만들어 지우므로 단일 Redis(클러스터 아님)를 전제한다.

local function typeOf(key)
    return redis.call('TYPE', key)['ok']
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

local keep = nil
if ARGV[1] == 'change' then
    if typeOf(KEYS[4]) ~= 'hash' then
        return -1
    end
    local s = redis.call('HMGET', KEYS[4], 'memberId', 'fmt')
    if s[1] ~= ARGV[2] or s[2] ~= '2' then
        return -1
    end
    keep = ARGV[3]
elseif ARGV[1] == 'reset' then
    if typeOf(KEYS[4]) ~= 'hash' or redis.call('HGET', KEYS[4], 'memberId') ~= ARGV[2]
            or redis.call('GET', KEYS[3]) ~= ARGV[3] then
        return -3
    end
else
    return -2
end

-- 1) 세션 폐기: 색인의 sid마다 세션이 있고 같은 회원 것일 때만 세션과 그 세션의 현재 Refresh 키를 지운다
local sids = {}
if indexType == 'set' then
    sids = redis.call('SMEMBERS', KEYS[1])
end
for _, sid in ipairs(sids) do
    if sid ~= keep then
        local sessionKey = ARGV[4] .. sid
        if typeOf(sessionKey) == 'hash' then
            local session = redis.call('HMGET', sessionKey, 'memberId', 'refreshHash')
            if session[1] == ARGV[2] then
                redis.call('DEL', sessionKey)
                if session[2] then
                    local refreshKey = ARGV[5] .. session[2]
                    if typeOf(refreshKey) == 'hash' and redis.call('HGET', refreshKey, 'sid') == sid then
                        redis.call('DEL', refreshKey)
                    end
                end
            end
        end
    end
end
-- 2) 색인 정리: 남길 sid 말고는 모두 뺀다(만료·다른 회원 sid 포함)
for _, sid in ipairs(sids) do
    if sid ~= keep then
        redis.call('SREM', KEYS[1], sid)
    end
end
-- 3) 진행 중인 OTP Challenge 무효(이전 비밀번호로 시작한 로그인)
local challenge = redis.call('GET', KEYS[2])
if challenge then
    redis.call('DEL', ARGV[6] .. challenge)
end
redis.call('DEL', KEYS[2])
-- 4) 재설정 토큰 삭제(재설정이면 이것이 소비다)
local token = redis.call('GET', KEYS[3])
if token then
    redis.call('DEL', ARGV[7] .. token)
end
redis.call('DEL', KEYS[3])
if ARGV[1] == 'reset' then
    redis.call('DEL', KEYS[4])
end
return 1
