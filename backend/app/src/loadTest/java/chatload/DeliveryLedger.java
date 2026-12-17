package chatload;

import java.lang.invoke.MethodHandles;
import java.lang.invoke.VarHandle;
import java.util.concurrent.atomic.LongAdder;

/**
 * 연결 × 메시지 수신 기록. 조합마다 1바이트이고 "없음·한 번·두 번 이상"만 구분한다. 두 번 이상에서 더 올리지 않으므로 아무리 많이 받아도 정상 수신으로
 * 되돌아가지 않는다. 실제 수신 수는 따로 센다. 한 연결의 수신은 한 번에 하나씩 처리된다(JDK WebSocket Listener).
 */
public final class DeliveryLedger {

    private static final VarHandle CELL = MethodHandles.arrayElementVarHandle(byte[].class);
    private static final byte MANY = 2;

    private final byte[][] cells;
    private final LongAdder received = new LongAdder();

    public DeliveryLedger(int connections, int messages) {
        cells = new byte[connections][messages];
    }

    public void received(int connection, int message) {
        byte[] row = cells[connection];
        byte current = (byte) CELL.getAcquire(row, message);
        if (current < MANY) {
            CELL.setRelease(row, message, (byte) (current + 1));
        }
        received.increment();
    }

    /** 0(없음), 1(한 번), 2(두 번 이상). */
    public int state(int connection, int message) {
        return (byte) CELL.getAcquire(cells[connection], message);
    }

    /** 중복을 포함한 실제 수신 수. */
    public long receivedCount() {
        return received.sum();
    }
}
