package chatload;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class DeliveryLedgerTest {

    @Test
    void distinguishesNoneOnceAndMorePerConnectionAndMessage() {
        DeliveryLedger ledger = new DeliveryLedger(2, 2);
        ledger.received(0, 0);
        ledger.received(1, 0);
        ledger.received(1, 0);

        assertThat(ledger.state(0, 0)).isEqualTo(1);
        assertThat(ledger.state(1, 0)).isEqualTo(2);
        assertThat(ledger.state(0, 1)).isZero();
        assertThat(ledger.receivedCount()).isEqualTo(3);
    }

    @ParameterizedTest
    @ValueSource(ints = {128, 255, 256, 257, 65_537}) // byte로 세면 0이나 1로 되돌아오는 수
    void repeatedDuplicatesNeverWrapBackToANormalDelivery(int times) {
        DeliveryLedger ledger = new DeliveryLedger(1, 1);
        for (int i = 0; i < times; i++) {
            ledger.received(0, 0);
        }

        assertThat(ledger.state(0, 0)).isEqualTo(2);
        assertThat(ledger.receivedCount()).isEqualTo(times);
    }
}
