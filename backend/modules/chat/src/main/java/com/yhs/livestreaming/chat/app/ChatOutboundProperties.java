package com.yhs.livestreaming.chat.app;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.util.unit.DataSize;

/**
 * 구독자 전송(outbound)의 과부하 보호 설정(CH-D062, CH-D064). 형식이 틀리거나 범위를 벗어나면 기동에 실패하고, 값은 재시작해야 바뀐다.
 *
 * <ul>
 *   <li>{@code send-reject-threshold}(기본 50,000): 기다리는 전송 작업이 이 수 이상이면 SEND를 거부한다. 1 이상이고 최종 상한보다
 *       작아야 한다.</li>
 *   <li>{@code queue-capacity}(기본 100,000): 전송 대기열의 최종 상한. 가득 차면 작업을 버리지 않고 넣으려던 스레드가 직접 보낸다.</li>
 *   <li>{@code session-buffer-size}(기본 128KB = 131,072byte, 1KB = 1,024byte, 단위를 생략하면 byte): 느린 연결 하나에 쌓아 둘 수 있는
 *       전송 내용의 한도. 넘으면 그 연결을 끊는다. 메시지 내용의 길이로 세므로 실제 JVM 메모리 사용량의 엄격한 상한은 아니다.</li>
 * </ul>
 */
@ConfigurationProperties("chat.outbound")
public record ChatOutboundProperties(Integer sendRejectThreshold, Integer queueCapacity, DataSize sessionBufferSize) {

    public ChatOutboundProperties {
        sendRejectThreshold = sendRejectThreshold == null ? 50_000 : sendRejectThreshold;
        queueCapacity = queueCapacity == null ? 100_000 : queueCapacity;
        sessionBufferSize = sessionBufferSize == null ? DataSize.ofKilobytes(128) : sessionBufferSize;
        // 대기열 상한은 거부 기준보다 커야 하므로 1 이상인 것도 함께 확인된다
        if (sendRejectThreshold < 1 || sendRejectThreshold >= queueCapacity) {
            throw new IllegalArgumentException("chat.outbound.send-reject-threshold는 1 이상이고 queue-capacity보다 작아야 한다: "
                    + sendRejectThreshold + ", " + queueCapacity);
        }
        if (sessionBufferSize.toBytes() < 1 || sessionBufferSize.toBytes() > Integer.MAX_VALUE) {
            throw new IllegalArgumentException("chat.outbound.session-buffer-size는 1byte 이상 " + Integer.MAX_VALUE
                    + "byte 이하여야 한다: " + sessionBufferSize);
        }
    }

    public int sessionBufferBytes() {
        return (int) sessionBufferSize.toBytes();
    }
}
