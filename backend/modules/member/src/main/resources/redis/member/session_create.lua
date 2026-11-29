-- 로그인 세션 + Refresh Token 해시 원자 저장(MB-D014), 회원별 세션 색인 등록(MB-D032).
-- KEYS[1] = auth:session:{sid}, KEYS[2] = auth:refresh:{sha256(refresh)}, KEYS[3] = auth:member:{memberId}:sessions
-- ARGV[1] = memberId, ARGV[2] = refreshHash, ARGV[3] = sid, ARGV[4] = expiresAt(epoch millis), ARGV[5] = 세션 키 접두사
-- 반환: 1 저장함, 0 키 충돌(아무것도 쓰지 않음), -2 색인 키 자료형 오류(아무것도 쓰지 않음)
-- 모든 확인을 쓰기 전에 끝낸다. Lua는 런타임 오류에서 앞선 쓰기를 되돌리지 않으므로(MB-D035 ⑤) 색인 등록을 세션보다
-- 먼저 한다: 중간에 멈추면 세션 없는 sid만 색인에 남고(전체 폐기 때 걸러짐), 색인에 없는 세션은 생기지 않는다.
-- 세션에는 형식 표지 fmt=2를 둔다(표지 없는 이전 세션은 검증·Refresh에서 무효, MB-D032).
-- 새 sid를 등록하기 전에 색인의 죽은 sid(세션 키 없음·HASH 아님·다른 회원·fmt=2 없음)를 색인에서만 뺀다(SREM만, 세션·
-- Refresh 키는 지우지 않음). 자연 만료된 sid가 로그인마다 늘어나는 색인 TTL 때문에 쌓이지 않게 한다. 비용은 색인 크기만큼의
-- 조회(O(N))이고, 이미 쌓인 색인은 첫 정리 때 한 번 길게 돈다. 색인 sid로 키를 만들므로 단일 Redis를 전제한다.
-- 정리 중에 멈춰도 남는 것은 덜 정리된 색인뿐이고 새 세션은 아직 없다(인증 쿠키 미발급).
if redis.call('EXISTS', KEYS[1]) == 1 or redis.call('EXISTS', KEYS[2]) == 1 then
    return 0
end
local indexType = redis.call('TYPE', KEYS[3])['ok']
if indexType ~= 'none' and indexType ~= 'set' then
    return -2
end
-- 정리로 마지막 sid가 빠지면 Redis가 빈 SET을 지우므로, 정리 전 만료 시각을 기억해 두고 줄이지 않는다
local previousExpiry = redis.call('PEXPIRETIME', KEYS[3])
if indexType == 'set' then
    for _, sid in ipairs(redis.call('SMEMBERS', KEYS[3])) do
        local sessionKey = ARGV[5] .. sid
        local live = false
        if redis.call('TYPE', sessionKey)['ok'] == 'hash' then
            local s = redis.call('HMGET', sessionKey, 'memberId', 'fmt')
            live = s[1] == ARGV[1] and s[2] == '2'
        end
        if not live then
            redis.call('SREM', KEYS[3], sid)
        end
    end
end
local expiresAt = tonumber(ARGV[4])
redis.call('SADD', KEYS[3], ARGV[3])
-- 색인 TTL은 늘리기만 한다(PEXPIRETIME: 만료 없음 -1, 키 없음 -2)
local targetExpiry = expiresAt
if previousExpiry > targetExpiry then
    targetExpiry = previousExpiry
end
if redis.call('PEXPIRETIME', KEYS[3]) < targetExpiry then
    redis.call('PEXPIREAT', KEYS[3], targetExpiry)
end
redis.call('HSET', KEYS[1], 'memberId', ARGV[1], 'refreshHash', ARGV[2], 'expiresAt', ARGV[4], 'fmt', '2')
redis.call('PEXPIREAT', KEYS[1], ARGV[4])
redis.call('HSET', KEYS[2], 'sid', ARGV[3], 'memberId', ARGV[1], 'expiresAt', ARGV[4])
redis.call('PEXPIREAT', KEYS[2], ARGV[4])
return 1
