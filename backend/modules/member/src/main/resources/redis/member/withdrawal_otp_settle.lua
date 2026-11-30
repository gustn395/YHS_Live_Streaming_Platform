-- 탈퇴 OTP 메일 발송 결과 반영(MB-D046 ②④).
-- KEYS[1] = auth:wotp:member:{id}
-- ARGV[1] = 발송한 issueId, ARGV[2] = 'CONFIRM'(발송 성공 확인) | 'CANCEL'(발송 실패: 그 OTP 삭제)
-- 반환: 1 반영 / 0 없음·다른 발급(새 발급은 건드리지 않음)
-- 발급 카운터와 60초 간격은 되돌리지 않는다.
if redis.call('TYPE', KEYS[1])['ok'] ~= 'hash' or redis.call('HGET', KEYS[1], 'issueId') ~= ARGV[1] then
    return 0
end
if ARGV[2] == 'CONFIRM' then
    redis.call('HSET', KEYS[1], 'confirmed', '1')
else
    redis.call('DEL', KEYS[1])
end
return 1
