package com.yhs.livestreaming.chat.out;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

/** CH-T046(CH-D008 (4)): 방송별 잠금 키. int4 2개 형태 (chat classid, 방송 ID를 접은 값). */
class ChatMessageLockKeyTest {

    @Test
    void classIdIsChatConstant() {
        assertThat(ChatMessageLockKey.CLASS_ID).isEqualTo(0x43484154); // "CHAT"
    }

    @Test
    void broadcastIdWithinIntRangeIsUsedAsIs() {
        assertThat(ChatMessageLockKey.objectId(1L)).isEqualTo(1);
        assertThat(ChatMessageLockKey.objectId(Integer.MAX_VALUE)).isEqualTo(Integer.MAX_VALUE);
    }

    @Test
    void sameBroadcastAlwaysGetsSameKey() {
        long big = (1L << 40) + 123;

        assertThat(ChatMessageLockKey.objectId(big)).isEqualTo(ChatMessageLockKey.objectId(big));
    }

    @Test
    void broadcastIdBeyondIntRangeFoldsHighAndLowHalvesWithXor() {
        long big = (1L << 32) + 5; // 상위 1, 하위 5

        assertThat(ChatMessageLockKey.objectId(big)).isEqualTo(1 ^ 5);
        assertThat(ChatMessageLockKey.objectId(big)).isEqualTo(ChatMessageLockKey.objectId(4L));
    }
}
