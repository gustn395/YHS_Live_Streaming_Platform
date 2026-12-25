package com.yhs.livestreaming.donation.in;

import com.yhs.livestreaming.donation.app.PublicDonationService;
import com.yhs.livestreaming.donation.in.dto.DonationSummaryResponse;
import com.yhs.livestreaming.donation.in.dto.PublicDonationPageResponse;
import com.yhs.livestreaming.global.error.CommonErrorCode;
import com.yhs.livestreaming.global.error.ProblemResponses;
import org.springframework.beans.propertyeditors.CustomNumberEditor;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.WebDataBinder;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.InitBinder;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;

/** 방송별 공개 후원 목록·합계 REST(DN-W07). 비로그인으로 부를 수 있다({@link DonationPublicEndpoints}). */
@RestController
@RequestMapping("/api/v1/broadcasts/{broadcastId:\\d+}/donations")
public class ApiV1PublicDonationController implements ApiV1PublicDonationSpec {

    private final PublicDonationService donations;

    ApiV1PublicDonationController(PublicDonationService donations) {
        this.donations = donations;
    }

    /** 빈 {@code size}를 생략과 구분해 400으로 보낸다. 생략은 그대로 null이다(채팅 기록 조회와 같다). */
    @InitBinder("size")
    void rejectEmptySize(WebDataBinder binder) {
        binder.registerCustomEditor(Integer.class, new CustomNumberEditor(Integer.class, false));
    }

    @Override
    @GetMapping
    public PublicDonationPageResponse listDonations(@PathVariable long broadcastId,
                                                    @RequestParam(required = false) String cursor,
                                                    @RequestParam(required = false) Integer size) {
        return PublicDonationPageResponse.from(donations.list(broadcastId, cursor, size));
    }

    @Override
    @GetMapping("/summary")
    public DonationSummaryResponse summarizeDonations(@PathVariable long broadcastId) {
        return DonationSummaryResponse.from(donations.summarize(broadcastId));
    }

    /** 숫자가 아니거나 자료형을 넘는 값도 범위 밖 값과 같은 코드로 준다(DN-D048 (2)). 입력 값은 되돌려 쓰지 않는다. */
    @ExceptionHandler(MethodArgumentTypeMismatchException.class)
    public ResponseEntity<ProblemDetail> handleTypeMismatch(MethodArgumentTypeMismatchException ex) {
        return ProblemResponses.of(CommonErrorCode.INVALID_INPUT, ex.getName() + " 값은 범위 안의 정수여야 합니다.");
    }
}
