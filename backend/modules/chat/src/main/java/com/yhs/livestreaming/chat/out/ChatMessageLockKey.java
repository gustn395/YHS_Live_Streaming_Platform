package com.yhs.livestreaming.chat.out;

/**
 * 방송별 메시지 저장 잠금의 PostgreSQL advisory lock 키(CH-D008 (4)). int4 2개 형태 {@code (CLASS_ID, objectId(broadcastId))}를 쓴다.
 *
 * <ul>
 *   <li>PostgreSQL에서 bigint 1개 키 공간과 int4 2개 키 공간은 겹치지 않는다. 다른 모듈(member의 관리 변경 고정 키 등)이 bigint 키를
 *       쓰는 한 구조적으로 충돌하지 않는다. int4 2개 형태를 쓰는 다른 모듈은 {@link #CLASS_ID}와 다른 값을 써야 한다(module.md).</li>
 *   <li>방송 ID(BIGINT)는 상위·하위 32비트를 XOR로 접는다. int 범위 안의 양수 ID는 그대로다. 접혀서 두 방송이 같은 키를 쓰면 서로
 *       기다릴 뿐이고, 같은 방송은 항상 같은 키라서 방송 안의 ID 순서 = 커밋 순서 보장은 유지된다.</li>
 * </ul>
 */
final class ChatMessageLockKey {

    /** chat 메시지 저장 잠금 classid. ASCII "CHAT". */
    static final int CLASS_ID = 0x43484154;

    private ChatMessageLockKey() {
    }

    static int objectId(long broadcastId) {
        return (int) (broadcastId ^ (broadcastId >>> 32));
    }
}
