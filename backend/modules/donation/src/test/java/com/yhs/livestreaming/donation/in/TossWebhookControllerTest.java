package com.yhs.livestreaming.donation.in;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

import com.yhs.livestreaming.donation.app.DonationLookupRequestService;
import com.yhs.livestreaming.donation.app.LookupRequestBusyException;
import com.yhs.livestreaming.donation.app.WebhookNotice;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.HexFormat;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.http.ResponseEntity;
import org.springframework.mock.web.MockHttpServletRequest;

/** DN-T061·T062·T069: Webhook 본문의 디코딩과 크기, 한도 초과 응답(DN-D054 (5)·(6), DN-D060). */
@ExtendWith(OutputCaptureExtension.class)
class TossWebhookControllerTest {

    private static final int LIMIT = 64 * 1024;
    private static final String HEAD = "{\"eventType\":\"PAYMENT_STATUS_CHANGED\",\"data\":{\"orderId\":\"o\","
            + "\"paymentKey\":\"k\",\"status\":\"CANCELED\",\"orderName\":\"";
    private static final String TAIL = "\"}}";

    private final DonationLookupRequestService requests = mock(DonationLookupRequestService.class);
    private final TossWebhookController controller = new TossWebhookController(requests);

    private int receive(byte[] body) {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.setContent(body);
        ResponseEntity<Void> response = controller.receive(request);
        assertThat(response.getBody()).isNull();
        return response.getStatusCode().value();
    }

    private static byte[] noticeWith(byte[] orderName) {
        ByteArrayOutputStream body = new ByteArrayOutputStream();
        body.writeBytes(HEAD.getBytes(StandardCharsets.UTF_8));
        body.writeBytes(orderName);
        body.writeBytes(TAIL.getBytes(StandardCharsets.UTF_8));
        return body.toByteArray();
    }

    /** 쓰지 않는 필드가 깨졌어도 형식 오류다. 대체 문자로 바꿔 받아들이지 않는다. */
    @ParameterizedTest
    @CsvSource({"ff, 쓰지 않는 바이트", "80, 앞이 없는 뒤 바이트", "eab0, 잘린 글자", "c080, 길게 쓴 NUL", "eda080, surrogate",
            "f4908080, 범위를 넘는 글자"})
    void invalidUtf8IsMalformedAndNeverReachesTheService(String hex, String reason, CapturedOutput output) {
        assertThat(receive(noticeWith(HexFormat.of().parseHex(hex)))).as(reason).isEqualTo(400);
        verifyNoInteractions(requests);
        assertThat(output).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(strings = {"치킨 후원", "👍🏽 응원 👨‍👩‍👧", "\uFFFD"})
    void validTextIsAccepted(String orderName) {
        assertThat(receive(noticeWith(orderName.getBytes(StandardCharsets.UTF_8)))).isEqualTo(200);
        verify(requests).request(new WebhookNotice("o", "k", "CANCELED"));
    }

    /** 크기는 글자 수가 아니라 바이트로 센다. */
    @ParameterizedTest
    @CsvSource({"0, 200", "1, 400"})
    void theLimitCountsBytesOfMultibyteText(int over, int expected) {
        int room = LIMIT + over - noticeWith(new byte[0]).length;
        String text = "가".repeat(room / 3) + "a".repeat(room % 3);
        byte[] body = noticeWith(text.getBytes(StandardCharsets.UTF_8));
        assertThat(body).hasSize(LIMIT + over);

        assertThat(receive(body)).isEqualTo(expected);
    }

    /** 누구나 보낼 수 있는 요청이라 거부마다 로그를 남기지 않는다. */
    @Test
    void aNoticeOverTheLimitIsAnsweredWith503WithoutALog(CapturedOutput output) {
        doThrow(new LookupRequestBusyException()).when(requests).request(any());

        assertThat(receive(noticeWith(new byte[0]))).isEqualTo(503);
        assertThat(output).isEmpty();
    }
}
