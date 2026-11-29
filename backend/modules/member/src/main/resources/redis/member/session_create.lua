-- 로그인 세션 + Refresh Token 해시 원자 저장(MB-D014), 회원별 세션 색인 등록(MB-D032).
-- KEYS[1] = auth:session:{sid}, KEYS[2] = auth:refresh:{sha256(refresh)}, KEYS[3] = auth:member:{memberId}:sessions
-- ARGV[1] = memberId, ARGV[2] = refreshHash, ARGV[3] = sid, ARGV[4] = expiresAt(epoch millis)
-- 반환: 1 저장함, 0 키 충돌(아무것도 쓰지 않음), -2 색인 키 자료형 오류(아무것도 쓰지 않음)
-- 모든 확인을 쓰기 전에 끝낸다. Lua는 런타임 오류에서 앞선 쓰기를 되돌리지 않으므로(MB-D035 ⑤) 색인 등록을 세션보다
-- 먼저 한다: 중간에 멈추면 세션 없는 sid만 색인에 남고(전체 폐기 때 걸러짐), 색인에 없는 세션은 생기지 않는다.
-- 세션에는 형식 표지 fmt=2를 둔다(표지 없는 이전 세션은 검증·Refresh에서 무효, MB-D032).
if redis.call('EXISTS', KEYS[1]) == 1 or redis.call('EXISTS', KEYS[2]) == 1 then
    return 0
end
local indexType = redis.call('TYPE', KEYS[3])['ok']
if indexType ~= 'none' and indexType ~= 'set' then
    return -2
end
local expiresAt = tonumber(ARGV[4])
redis.call('SADD', KEYS[3], ARGV[3])
-- 색인 TTL은 늘리기만 한다(PEXPIRETIME: 만료 없음 -1, 키 없음 -2)
local indexExpiry = redis.call('PEXPIRETIME', KEYS[3])
if indexExpiry < expiresAt then
    redis.call('PEXPIREAT', KEYS[3], ARGV[4])
end
redis.call('HSET', KEYS[1], 'memberId', ARGV[1], 'refreshHash', ARGV[2], 'expiresAt', ARGV[4], 'fmt', '2')
redis.call('PEXPIREAT', KEYS[1], ARGV[4])
redis.call('HSET', KEYS[2], 'sid', ARGV[3], 'memberId', ARGV[1], 'expiresAt', ARGV[4])
redis.call('PEXPIREAT', KEYS[2], ARGV[4])
return 1
