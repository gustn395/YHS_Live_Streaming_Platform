package com.yhs.livestreaming.broadcast.in;

import com.yhs.livestreaming.broadcast.app.BroadcastService;
import com.yhs.livestreaming.broadcast.in.dto.BroadcastCreateRequest;
import com.yhs.livestreaming.broadcast.in.dto.BroadcastResponse;
import com.yhs.livestreaming.broadcast.in.dto.MyBroadcastPageResponse;
import com.yhs.livestreaming.broadcast.in.dto.PublicBroadcastPageResponse;
import com.yhs.livestreaming.global.auth.AuthenticatedMember;
import com.yhs.livestreaming.global.auth.CurrentMember;
import jakarta.validation.Valid;
import java.net.URI;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 방송 생성·상세·내 방송 REST(BC-W02, BC-D024~D027). 공개 경로는 숫자 ID 상세뿐이고({@link BroadcastPublicEndpoints}), 나머지는
 * global 보안 체인이 인증·CSRF를 먼저 검사한다(G-D004, G-D014). 소유자는 인증 주체에서만 꺼낸다.
 */
@RestController
@RequestMapping("/api/v1/broadcasts")
public class ApiV1BroadcastController implements ApiV1BroadcastSpec {

    private final BroadcastService broadcasts;

    ApiV1BroadcastController(BroadcastService broadcasts) {
        this.broadcasts = broadcasts;
    }

    @Override
    @PostMapping
    public ResponseEntity<BroadcastResponse> create(@CurrentMember AuthenticatedMember me,
                                                    @Valid @RequestBody BroadcastCreateRequest request) {
        BroadcastResponse body = BroadcastResponse.from(
                broadcasts.create(me.memberId(), request.title(), request.description()));
        return ResponseEntity.created(URI.create("/api/v1/broadcasts/" + body.id())).body(body);
    }

    @Override
    @GetMapping("/{id:\\d+}")
    public ResponseEntity<BroadcastResponse> getDetail(@PathVariable long id) {
        return ResponseEntity.ok(BroadcastResponse.from(broadcasts.getDetail(id)));
    }

    @Override
    @GetMapping
    public ResponseEntity<PublicBroadcastPageResponse> getPublicList(@RequestParam(required = false) String keyword,
                                                                     @RequestParam(required = false) Integer page,
                                                                     @RequestParam(required = false) Integer size) {
        return ResponseEntity.ok(PublicBroadcastPageResponse.from(broadcasts.findPublic(keyword, page, size)));
    }

    @Override
    @GetMapping("/me")
    public ResponseEntity<MyBroadcastPageResponse> getMine(@CurrentMember AuthenticatedMember me,
                                                           @RequestParam(required = false) Integer page,
                                                           @RequestParam(required = false) Integer size) {
        return ResponseEntity.ok(MyBroadcastPageResponse.from(broadcasts.findMine(me.memberId(), page, size)));
    }
}
