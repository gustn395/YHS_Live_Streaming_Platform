package com.yhs.livestreaming.donation.in;

import com.yhs.livestreaming.donation.app.DonationErrorCode;
import com.yhs.livestreaming.donation.app.DonationOrderCreateService;
import com.yhs.livestreaming.donation.app.DonationOrderPlacement;
import com.yhs.livestreaming.donation.app.DonationOrderService;
import com.yhs.livestreaming.donation.app.InvalidDonationOrderException;
import com.yhs.livestreaming.donation.in.dto.DonationOrderCreateRequest;
import com.yhs.livestreaming.donation.in.dto.DonationOrderResponse;
import com.yhs.livestreaming.global.auth.AuthenticatedMember;
import com.yhs.livestreaming.global.auth.CurrentMember;
import jakarta.validation.Valid;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** 후원 주문 REST(DN-W03, DN-D024). global 보안 체인이 인증·CSRF를 먼저 검사하고(G-D004, G-D014), 후원자는 인증 주체에서만 꺼낸다. */
@RestController
@RequestMapping("/api/v1/donations/orders")
public class ApiV1DonationOrderController implements ApiV1DonationOrderSpec {

    private final DonationOrderCreateService creation;
    private final DonationOrderService orders;

    ApiV1DonationOrderController(DonationOrderCreateService creation, DonationOrderService orders) {
        this.creation = creation;
        this.orders = orders;
    }

    /** 새로 만들면 201, 같은 요청의 기존 주문이면 200이다(DN-D023 (2)). */
    @Override
    @PostMapping
    public ResponseEntity<DonationOrderResponse> createOrder(@CurrentMember AuthenticatedMember me,
                                                             @Valid @RequestBody DonationOrderCreateRequest request) {
        DonationOrderPlacement placement = creation.create(request.toCommand(me.memberId()));
        return ResponseEntity.status(placement.created() ? HttpStatus.CREATED : HttpStatus.OK)
                .body(DonationOrderResponse.from(placement.order()));
    }

    @Override
    @GetMapping("/{orderId}")
    public DonationOrderResponse getOrder(@PathVariable String orderId, @CurrentMember AuthenticatedMember me) {
        return DonationOrderResponse.from(orders.get(parse(orderId), me.memberId()));
    }

    @Override
    @PostMapping("/{orderId}/cancel")
    public DonationOrderResponse cancelOrder(@PathVariable String orderId, @CurrentMember AuthenticatedMember me) {
        return DonationOrderResponse.from(orders.cancel(parse(orderId), me.memberId()));
    }

    @ExceptionHandler(InvalidDonationOrderException.class)
    public ResponseEntity<ProblemDetail> handleInvalidOrder(InvalidDonationOrderException ex) {
        return DonationOrderProblems.of(ex);
    }

    /** UUID 표준 표기가 아니면 그런 주문은 없다. 표기가 달라도 같은 UUID가 되는 값({@code 1-1-1-1-1})은 받지 않는다. */
    private static UUID parse(String orderId) {
        try {
            UUID parsed = UUID.fromString(orderId);
            if (parsed.toString().equalsIgnoreCase(orderId)) {
                return parsed;
            }
        } catch (IllegalArgumentException malformed) {
            // 아래에서 없는 주문과 똑같이 거부한다
        }
        throw DonationErrorCode.ORDER_NOT_FOUND.toException();
    }
}
