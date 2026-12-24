package com.yhs.livestreaming.donation.out;

import com.yhs.livestreaming.donation.app.GatewayPayment;
import com.yhs.livestreaming.donation.app.GatewayPaymentStatus;
import com.yhs.livestreaming.donation.app.PaymentApprovalCommand;
import com.yhs.livestreaming.donation.app.PaymentApprovalResult;
import com.yhs.livestreaming.donation.app.PaymentGateway;
import com.yhs.livestreaming.donation.app.PaymentLookupResult;
import java.io.IOException;
import java.math.BigDecimal;
import java.net.http.HttpClient;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Pattern;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.core.NestedExceptionUtils;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.InvalidMediaTypeException;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClient.RequestHeadersSpec.ConvertibleClientHttpResponse;

/**
 * Toss Payments 결제 승인·조회(DN-D002). 결과 분류는 DN-D017, 타임아웃과 재시도 없음은 DN-D018이다.
 *
 * <p>승인: {@code POST /v1/payments/confirm}이 200이고 필수 필드가 있으며 {@code status=DONE}이면 성공이다. {@link #REJECTIONS}의 오류
 * 코드가 문서의 HTTP 상태와 함께 오면 명확한 실패다. 나머지는 모두 불확실이다.
 *
 * <p>조회: {@code GET /v1/payments/{paymentKey}}. 결제위젯 연동 키로는 orderId 조회를 할 수 없다. 200과 필수 필드가 있을 때만 결제를
 * 돌려준다.
 *
 * <p>요청이 이미 전달됐을 수 있으므로 예상하지 못한 예외도 던지지 않고 불확실로 돌려준다.
 *
 * <p>로그에는 HTTP 상태, 형식을 확인한 오류 코드, 예외 클래스 이름만 남긴다. 예외 메시지에는 paymentKey가 든 URL이나 응답 본문이 들어갈 수
 * 있어 예외를 로그에 넘기지 않는다(DN-D019 (3)).
 */
@Component
@EnableConfigurationProperties(TossPaymentsProperties.class)
public class TossPaymentsClient implements PaymentGateway {

    private static final Logger log = LoggerFactory.getLogger(TossPaymentsClient.class);

    /** 결제 거절·미승인이 공식 문서에서 명확한 오류 코드와 그 HTTP 상태(DN-D017 (3)). */
    private static final Map<String, HttpStatus> REJECTIONS = Map.of(
            "REJECT_CARD_COMPANY", HttpStatus.FORBIDDEN,
            "REJECT_CARD_PAYMENT", HttpStatus.FORBIDDEN,
            "REJECT_ACCOUNT_PAYMENT", HttpStatus.FORBIDDEN,
            "INVALID_REJECT_CARD", HttpStatus.BAD_REQUEST,
            "NOT_ALLOWED_POINT_USE", HttpStatus.BAD_REQUEST);

    private static final Pattern ERROR_CODE = Pattern.compile("[A-Z][A-Z0-9_]{0,99}");
    private static final String IDEMPOTENCY_KEY = "Idempotency-Key";
    private static final String CONFIRM = "Toss 결제 승인";
    private static final String LOOKUP = "Toss 결제 조회";
    /** 로거를 거치지 않고 요청 URI(paymentKey 포함)를 바로 출력하는 JDK 옵션. */
    private static final String JDK_DEBUG = "jdk.internal.httpclient.debug";
    /** 로거를 거치지 않고 HTTP/2 요청 헤더(시크릿 키 포함)를 바로 출력하는 JDK 옵션. */
    private static final String JDK_HPACK_LOG = "jdk.internal.httpclient.hpack.log.level";

    private final RestClient confirmClient;
    private final RestClient lookupClient;

    public TossPaymentsClient(TossPaymentsProperties properties) {
        requireOff(JDK_DEBUG, "false");
        requireOff(JDK_HPACK_LOG, "NONE");
        HttpClient httpClient = HttpClient.newBuilder().connectTimeout(properties.connectTimeout()).build();
        this.confirmClient = restClient(properties, httpClient, properties.confirmReadTimeout());
        this.lookupClient = restClient(properties, httpClient, properties.lookupReadTimeout());
    }

    /** 이 출력은 로그 설정으로 막을 수 없어 기동을 거부한다(DN-D025). */
    private static void requireOff(String option, String off) {
        String value = System.getProperty(option);
        if (value != null && !value.equalsIgnoreCase(off)) {
            throw new IllegalStateException(
                    "-D" + option + "를 켜면 결제 요청 정보가 그대로 출력되므로 이 옵션을 빼고 실행해야 한다");
        }
    }

    private static RestClient restClient(TossPaymentsProperties properties, HttpClient httpClient, Duration readTimeout) {
        JdkClientHttpRequestFactory requestFactory = new JdkClientHttpRequestFactory(httpClient);
        requestFactory.setReadTimeout(readTimeout);
        return RestClient.builder()
                .baseUrl(properties.baseUrl().toString())
                .requestFactory(requestFactory)
                // 시크릿 키가 사용자 이름이고 비밀번호는 없다
                .defaultHeaders(headers -> headers.setBasicAuth(properties.secretKey(), "", StandardCharsets.UTF_8))
                .build();
    }

    @Override
    public PaymentApprovalResult approve(PaymentApprovalCommand command) {
        try {
            return confirmClient.post()
                    .uri("/v1/payments/confirm")
                    .header(IDEMPOTENCY_KEY, "donation-confirm-" + command.orderId())
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(new ConfirmRequest(command.paymentKey(), command.orderId(), command.amount()))
                    .exchange((request, response) -> judgeApproval(response));
        } catch (RuntimeException ex) {
            return new PaymentApprovalResult.Uncertain(logUncertain(CONFIRM, causeOf(ex)));
        }
    }

    private static PaymentApprovalResult judgeApproval(
            ConvertibleClientHttpResponse response) throws IOException {
        int status = response.getStatusCode().value();
        if (status == HttpStatus.OK.value()) {
            Optional<GatewayPayment> payment = readPayment(response);
            if (payment.isEmpty()) {
                return new PaymentApprovalResult.Uncertain(logUncertain(CONFIRM, "status=200, 읽을 수 없는 응답"));
            }
            if (payment.get().status() != GatewayPaymentStatus.DONE) {
                return new PaymentApprovalResult.Uncertain(
                        logUncertain(CONFIRM, "status=200, 결제 상태=" + payment.get().status()));
            }
            return new PaymentApprovalResult.Approved(payment.get());
        }
        String code = readErrorCode(response);
        HttpStatus documented = REJECTIONS.get(code);
        if (documented != null && documented.value() == status) {
            log.info("{} 거절: code={}", CONFIRM, code);
            return new PaymentApprovalResult.Rejected(code);
        }
        return new PaymentApprovalResult.Uncertain(logUncertain(CONFIRM, "status=" + status + ", code=" + code));
    }

    @Override
    public PaymentLookupResult findPayment(String paymentKey) {
        try {
            return lookupClient.get()
                    .uri("/v1/payments/{paymentKey}", paymentKey)
                    .exchange((request, response) -> judgeLookup(response));
        } catch (RuntimeException ex) {
            return new PaymentLookupResult.Uncertain(logUncertain(LOOKUP, causeOf(ex)));
        }
    }

    private static PaymentLookupResult judgeLookup(
            ConvertibleClientHttpResponse response) throws IOException {
        int status = response.getStatusCode().value();
        if (status == HttpStatus.OK.value()) {
            return readPayment(response).<PaymentLookupResult>map(PaymentLookupResult.Found::new)
                    .orElseGet(() -> new PaymentLookupResult.Uncertain(logUncertain(LOOKUP, "status=200, 읽을 수 없는 응답")));
        }
        return new PaymentLookupResult.Uncertain(logUncertain(LOOKUP, "status=" + status + ", code=" + readErrorCode(response)));
    }

    private static Optional<GatewayPayment> readPayment(
            ConvertibleClientHttpResponse response) {
        return isJson(response.getHeaders())
                ? Optional.ofNullable(response.bodyTo(PaymentResponse.class)).flatMap(PaymentResponse::toPayment)
                : Optional.empty();
    }

    /** 응답의 오류 코드. 외부 값이라 코드 형식이 아니면 원문 대신 "형식 오류"로 바꾼다. */
    private static String readErrorCode(ConvertibleClientHttpResponse response) {
        ErrorResponse body = isJson(response.getHeaders()) ? response.bodyTo(ErrorResponse.class) : null;
        String code = body == null ? null : body.anyCode();
        return code != null && ERROR_CODE.matcher(code).matches() ? code : "형식 오류";
    }

    /** 형식이 잘못된 Content-Type은 JSON이 아닌 것으로 본다. */
    private static boolean isJson(HttpHeaders headers) {
        try {
            return MediaType.APPLICATION_JSON.isCompatibleWith(headers.getContentType());
        } catch (InvalidMediaTypeException ex) {
            return false;
        }
    }

    private static String causeOf(Throwable ex) {
        return "cause=" + NestedExceptionUtils.getMostSpecificCause(ex).getClass().getName();
    }

    private static String logUncertain(String operation, String reason) {
        log.warn("{} 결과 불확실: {}", operation, reason);
        return reason;
    }

    record ConfirmRequest(String paymentKey, String orderId, long amount) {

        /** Spring의 본문 로그(DEBUG)가 이 값을 쓴다. */
        @Override
        public String toString() {
            return "ConfirmRequest[orderId=" + orderId + ", amount=" + amount + "]";
        }
    }

    /** Payment 객체 중 쓰는 필드만. 금액은 소수점이 잘리지 않게 BigDecimal로 받는다. */
    record PaymentResponse(String paymentKey, String orderId, String status, BigDecimal totalAmount, String currency) {

        /** 필수 필드가 없거나, 모르는 상태이거나, 금액이 long 범위의 정수가 아니면 비어 있다. */
        Optional<GatewayPayment> toPayment() {
            if (paymentKey == null || orderId == null || status == null || totalAmount == null || currency == null) {
                return Optional.empty();
            }
            try {
                return Optional.of(new GatewayPayment(paymentKey, orderId, GatewayPaymentStatus.valueOf(status),
                        totalAmount.longValueExact(), currency));
            } catch (IllegalArgumentException | ArithmeticException ex) {
                return Optional.empty();
            }
        }

        @Override
        public String toString() {
            return "PaymentResponse[***]";
        }
    }

    /** 오류 응답. 버전에 따라 {@code code}가 최상위 또는 {@code error} 안에 있다. */
    record ErrorResponse(String code, ErrorBody error) {

        String anyCode() {
            return code != null || error == null ? code : error.code();
        }

        @Override
        public String toString() {
            return "ErrorResponse[***]";
        }
    }

    record ErrorBody(String code) {

        @Override
        public String toString() {
            return "ErrorBody[***]";
        }
    }
}
