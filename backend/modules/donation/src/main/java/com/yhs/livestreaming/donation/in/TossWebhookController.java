package com.yhs.livestreaming.donation.in;

import com.yhs.livestreaming.donation.app.DonationLookupRequestService;
import com.yhs.livestreaming.donation.app.LookupRequestBusyException;
import com.yhs.livestreaming.donation.app.WebhookNotice;
import io.swagger.v3.oas.annotations.Hidden;
import jakarta.servlet.http.HttpServletRequest;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.json.JsonParseException;
import org.springframework.boot.json.JsonParser;
import org.springframework.boot.json.JsonParserFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.transaction.TransactionException;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Toss 결제 Webhook 수신(DN-D054). 발신자를 확인할 수 없으므로 조회를 예약하기만 하고, 예약했는지 무시했는지 응답으로 알리지 않는다. 응답은 본문이 없다:
 * 200은 받았음, 400은 형식 오류, 503은 저장 실패나 동시 처리 한도 초과다. 200이 아니면 Toss가 다시 보낸다.
 *
 * <p>원문에는 {@code paymentKey}와 개인정보가 있다. 공통 예외 처리로 넘기면 예외가 로그에 남으므로 여기서 모두 처리하고, 값은 남기지 않는다.
 */
@Hidden
@RestController
class TossWebhookController {

    static final String PATH = "/api/v1/donations/webhooks/toss";
    private static final Logger log = LoggerFactory.getLogger(TossWebhookController.class);
    private static final int MAX_BODY_BYTES = 64 * 1024;
    private static final String PAYMENT_STATUS_CHANGED = "PAYMENT_STATUS_CHANGED";

    private final DonationLookupRequestService requests;
    private final JsonParser json = JsonParserFactory.getJsonParser();

    TossWebhookController(DonationLookupRequestService requests) {
        this.requests = requests;
    }

    /** 본문은 직접 읽는다. {@code Content-Length}는 없거나 틀릴 수 있어 실제로 읽은 크기로 제한한다(DN-D054 (6)). */
    @PostMapping(PATH)
    ResponseEntity<Void> receive(HttpServletRequest request) {
        WebhookNotice notice;
        try {
            byte[] body = request.getInputStream().readNBytes(MAX_BODY_BYTES + 1);
            if (body.length > MAX_BODY_BYTES) {
                return answer(HttpStatus.BAD_REQUEST);
            }
            notice = parse(decode(body));
        } catch (IOException | JsonParseException | MalformedNoticeException malformed) {
            return answer(HttpStatus.BAD_REQUEST);
        }
        if (notice != null) {
            try {
                requests.request(notice);
            } catch (LookupRequestBusyException busy) {
                return answer(HttpStatus.SERVICE_UNAVAILABLE); // 누구나 보낼 수 있어 거부마다 로그를 남기지 않는다(DN-D060)
            } catch (DataAccessException | TransactionException ex) {
                log.error("결제 Webhook의 조회 예약을 저장하지 못했다: type={}", ex.getClass().getName());
                return answer(HttpStatus.SERVICE_UNAVAILABLE);
            }
        }
        return answer(HttpStatus.OK);
    }

    private static ResponseEntity<Void> answer(HttpStatus status) {
        return ResponseEntity.status(status).build();
    }

    /** 잘못된 UTF-8은 대체 문자로 바꾸지 않고 형식 오류로 본다. */
    private static String decode(byte[] body) throws CharacterCodingException {
        return StandardCharsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(body)).toString();
    }

    /** @return 처리하지 않는 이벤트면 null. 이때 나머지 필드는 보지 않는다 */
    private WebhookNotice parse(String body) {
        Map<String, Object> event = json.parseMap(body);
        if (event == null) {
            throw new MalformedNoticeException();
        }
        if (!PAYMENT_STATUS_CHANGED.equals(text(event, "eventType"))) {
            return null;
        }
        if (!(event.get("data") instanceof Map<?, ?> payment)) {
            throw new MalformedNoticeException();
        }
        return new WebhookNotice(text(payment, "orderId"), text(payment, "paymentKey"), text(payment, "status"));
    }

    private static String text(Map<?, ?> json, String field) {
        if (json.get(field) instanceof String value && !value.isBlank()) {
            return value;
        }
        throw new MalformedNoticeException();
    }

    private static final class MalformedNoticeException extends RuntimeException {
    }
}
