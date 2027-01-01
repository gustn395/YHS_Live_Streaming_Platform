// 자동 생성 파일. 손으로 고치지 않는다.
// 원본: docs/api/openapi.json(OpenAPI 스냅샷). 재생성: npm run api:generate (규칙: docs/api/README.md, RF-D020)
export interface paths {
    "/api/v1/admin/members": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        /**
         * 회원 목록·검색
         * @description 회원을 memberId 내림차순으로 페이지 단위로 돌려준다. 조건은 모두 AND다. status·role·accountType은 정확히 일치, username·email은 앞뒤 공백 제거·소문자 뒤 접두 일치(2자 이상, username 최대 20자, email 최대 255자, %·_는 글자 그대로). 빈 검색어는 조건이 아니다.
         */
        get: operations["search"];
        put?: never;
        post?: never;
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/admin/members/{memberId}": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        /** 회원 단건 조회 */
        get: operations["get"];
        put?: never;
        post?: never;
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/admin/members/{memberId}/role": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get?: never;
        /**
         * 회원 역할 변경
         * @description ACTIVE·DISABLED 회원의 역할을 바꾸고 변경 후 정보를 돌려준다. 그 회원의 모든 로그인 세션을 폐기하므로 다시 로그인하면 새 역할이 적용된다. 사유와 함께 감사 이력에 남는다.
         */
        put: operations["changeRole"];
        post?: never;
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/admin/members/{memberId}/status": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get?: never;
        /**
         * 회원 정지·해제
         * @description ACTIVE 회원을 정지(DISABLED)하거나 DISABLED 회원을 해제(ACTIVE)하고 변경 후 정보를 돌려준다. 정지는 그 회원의 모든 로그인 세션·진행 중 OTP·재설정 링크를 무효로 하고, 해제는 남아 있는 OTP·재설정 링크를 지운다(정지 전 로그인은 되살아나지 않는다). 사유와 함께 감사 이력에 남는다.
         */
        put: operations["changeStatus"];
        post?: never;
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/auth/csrf": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        /**
         * CSRF 토큰 발급
         * @description XSRF-TOKEN 쿠키를 발급한다. 상태를 바꾸는 요청(로그인·가입·OTP 포함)은 이 쿠키 값을 X-XSRF-TOKEN 헤더로 보내야 한다.
         */
        get: operations["csrf"];
        put?: never;
        post?: never;
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/auth/login": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get?: never;
        put?: never;
        /**
         * 로그인 1차 인증(아이디·비밀번호)
         * @description 비밀번호가 맞으면 이메일로 4자리 OTP를 보내고 OTP Challenge 쿠키(__Host-yhs_otp, HttpOnly, 10분)를 준다. 토큰은 아직 발급하지 않는다. 계정이 없거나 비밀번호가 틀려도 같은 401을 준다.
         */
        post: operations["login"];
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/auth/logout": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get?: never;
        put?: never;
        /**
         * 로그아웃
         * @description 이 브라우저의 Access·Refresh 쿠키가 가리키는 로그인 세션을 서버에서 폐기하고 인증 쿠키를 지우며 CSRF 토큰을 새로 발급한다. Access가 만료돼도 Refresh 쿠키로 폐기한다. 폐기할 세션이 없어도 204다. 저장소 장애면 503이고 쿠키·CSRF 토큰을 남긴다(다시 시도).
         */
        post: operations["logout"];
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/auth/otp/resend": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get?: never;
        put?: never;
        /**
         * OTP 재발송
         * @description 같은 Challenge 안에서 새 OTP를 보낸다. 이전 OTP는 무효가 된다. 회원 단위 60초 간격·시간당 5회·24시간 20회 제한. Challenge 만료(로그인 후 10분)는 늘어나지 않는다.
         */
        post: operations["resendOtp"];
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/auth/otp/verify": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get?: never;
        put?: never;
        /**
         * OTP 확인(로그인 완료)
         * @description OTP가 맞으면 Access Token(__Host-yhs_at, 15분)·Refresh Token(__Secure-yhs_rt, 7일 절대 만료) 쿠키를 주고 Challenge 쿠키를 지우며 CSRF 토큰을 새로 발급한다. 가입 후 첫 OTP 성공이면 계정이 ACTIVE가 된다. 요청에 이 브라우저의 이전 Access·Refresh 쿠키가 있으면 그 이전 로그인 세션을 서버에서 폐기한다(폐기에 실패해도 로그인은 성공한다).
         */
        post: operations["verifyOtp"];
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/auth/password-reset": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get?: never;
        put?: never;
        /**
         * 비밀번호 재설정 요청
         * @description 이메일로 비밀번호 재설정 링크를 요청한다. 계정이 있든 없든, 보낼 수 없는 상태든 응답은 항상 같은 202다. 사용 중인 비밀번호 가입 계정(ACTIVE LOCAL)일 때만 30분 동안 한 번 쓸 수 있는 링크를 보내고, 새로 요청하면 이전 링크는 쓸 수 없다. 같은 계정은 60초에 한 번·1시간 5번·24시간 20번까지만 보낸다(넘어도 응답은 같다).
         */
        post: operations["requestPasswordReset"];
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/auth/password-reset/confirm": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get?: never;
        put?: never;
        /**
         * 비밀번호 재설정 확정
         * @description 재설정 링크의 토큰(URL fragment #token=)과 새 비밀번호로 비밀번호를 바꾼다. 성공하면 그 회원의 모든 로그인 세션이 폐기되고 자동으로 로그인하지 않는다(다시 로그인). 새 비밀번호가 정책에 맞지 않거나 유출 비밀번호를 확인할 수 없으면 링크는 그대로 다시 쓸 수 있다.
         */
        post: operations["confirmPasswordReset"];
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/auth/refresh": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get?: never;
        put?: never;
        /**
         * 로그인 연장(Refresh)
         * @description Refresh Token 쿠키(__Secure-yhs_rt)만으로 인증한다. Access 쿠키가 없거나 만료돼도 된다. 성공하면 같은 로그인 세션에 새 Access·Refresh 쿠키를 주고 이전 Refresh Token은 다시 쓸 수 없다(7일 절대 만료는 늘어나지 않는다). 이미 쓴 Refresh Token을 다시 보내면 로그인 세션 전체가 폐기된다. CSRF 토큰은 새로 만들지 않는다. 401·403이면 Access·Refresh 쿠키를 지우고, 그 밖의 실패에서는 쿠키를 남긴다.
         */
        post: operations["refresh"];
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/auth/signup": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get?: never;
        put?: never;
        /**
         * 일반 회원가입
         * @description username·비밀번호·이메일·닉네임으로 가입한다. 가입 직후 계정은 PENDING·이메일 미확인이며 로그인 토큰을 발급하지 않는다. 비밀번호는 10~30자(NFC 정규화 뒤 code point 기준)이고 아이디·서비스 이름을 바탕으로 한 비밀번호와 유출된 적이 있는 비밀번호(HIBP 확인)는 거부한다. 유출 여부를 확인할 수 없으면 가입하지 않는다(503).
         */
        post: operations["signup"];
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/broadcasts": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        /**
         * 공개 방송 목록
         * @description 누구나 조회할 수 있다. 삭제되지 않은 LIVE·INTERRUPTED 방송만 LIVE 먼저, 같은 상태는 시작 시각 내림차순(같으면 ID 내림차순)으로 돌려준다. READY·ENDED 방송은 나오지 않는다. 검색어는 제목 부분 일치이고 대소문자를 구분하지 않으며, %·_·\도 글자 그대로 찾는다. 같은 데이터에서는 페이지 경계가 안정적이지만, 요청 사이에 방송 상태가 바뀌면 페이지 사이에 중복·누락이 생길 수 있다.
         */
        get: operations["getPublicList"];
        put?: never;
        /**
         * 방송 생성
         * @description 로그인한 회원의 READY 방송을 만든다. 소유자는 인증 정보로 정하고 요청 본문에 받지 않는다. 제목·설명은 앞뒤 공백을 제거한 뒤 검사·저장한다(제목 1~150자, 설명 최대 500자, 글자 수는 유니코드 문자 기준). 소유자 회원을 찾지 못하면 아무것도 저장하지 않는다. 저장 전에 회원 상태를 확인하며, 활성 회원이 아니면(가입 대기·정지·탈퇴) 403이다. 회원 상태 변경(탈퇴·정지)과 겹쳐 확인이 제한 시간 안에 끝나지 않으면 409이며 자동 재시도하지 않는다.
         */
        post: operations["create"];
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/broadcasts/me": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        /**
         * 내 방송 목록
         * @description 로그인한 회원 본인의 방송 중 삭제되지 않은 것을 등록 시각 내림차순(같으면 ID 내림차순)으로 돌려준다.
         */
        get: operations["getMine"];
        put?: never;
        post?: never;
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/broadcasts/{broadcastId}/chats": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        /**
         * 채팅 기록 조회
         * @description 누구나 조회할 수 있다. 방송의 메시지를 messageId 내림차순(최신 먼저)으로 돌려주고, 응답의 nextCursor를 다음 요청의 before로 넘기면 더 오래된 페이지를 받는다. 논리 삭제된 메시지와 보관기간(기본 30일)이 지난 메시지는 나오지 않는다. LIVE·INTERRUPTED·ENDED 방송은 기록을, READY 방송은 빈 목록을 준다. 같은 커서는 조회 대상 데이터가 같을 때 같은 결과를 준다. 페이지 사이에 새 메시지가 저장돼도 더 오래된 방향 조회에는 중복·누락이 없지만, 기존 메시지가 삭제·만료되면 결과가 달라질 수 있다. after를 주면 그 messageId보다 큰 메시지를 오름차순으로 돌려주고, 이때 nextCursor는 다음 요청의 after로 넘긴다(재연결 뒤 누락 복구). 여러 페이지는 한 시점의 스냅샷이 아니며 messageId는 방송 안에서 연속하지 않는다. from을 주면 createdAt이 그 시각 이후(같은 시각 포함)인 메시지 중 messageId가 가장 작은 것부터 오름차순으로 돌려주고, 이때도 nextCursor는 다음 요청의 after로 넘긴다(다시보기의 채팅). 시작 위치는 서버가 그것을 찾는 시점의 메시지로 정한다. from은 시작 위치만 정하고 정렬은 messageId다. 서버 시각이 뒤로 조정된 적이 있으면 from보다 이른 메시지가 섞이거나 createdAt이 커지는 순서가 아닐 수 있다. 끝 시각은 받지 않는다.
         */
        get: operations["getHistory"];
        put?: never;
        post?: never;
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/broadcasts/{broadcastId}/chats/connections": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        /**
         * 채팅 접속자 수 조회
         * @description 누구나 조회할 수 있다. 방송 채팅을 지금 구독 중인 연결 수이며 사람 수나 시청자 수가 아니다. 같은 사람이 탭을 두 개 열면 2이고 비로그인 연결도 센다. 방송 상태와 관계없이 실제 값을 준다. 값은 조금 늦게 반영되며, 서버 재시작이나 저장소 장애 뒤에는 잠시 실제보다 많거나 적을 수 있다. 지금 집계할 수 없으면 connectionCount가 null이다.
         */
        get: operations["getConnectionCount"];
        put?: never;
        post?: never;
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/broadcasts/{broadcastId}/chats/{messageId}": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get?: never;
        put?: never;
        post?: never;
        /**
         * 채팅 메시지 삭제
         * @description 작성자와 그 방송 소유자만 지울 수 있다(관리자 역할만으로는 지울 수 없다). 논리 삭제이며 지운 메시지는 기록 조회에 나오지 않는다. 방송이 종료된 뒤에도 지울 수 있다. 이미 지운 메시지를 다시 지워도 204이고 아무것도 바꾸지 않는다. 실제로 지운 요청만 커밋 뒤 채팅 Topic에 MESSAGE_DELETED를 한 번 발행하며 수신은 보장하지 않는다.
         */
        delete: operations["delete_2"];
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/broadcasts/{broadcastId}/comments": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        /**
         * 댓글 목록
         * @description 방송의 댓글을 최신순(작성 시각 내림차순, 같으면 ID 내림차순)으로 조회한다. 로그인하지 않아도 되고 방송 상태와 관계없다. 삭제된 댓글은 목록과 전체 수에서 빠진다. 마지막 페이지를 넘으면 빈 목록이다. 페이지를 넘기는 사이 댓글이 작성·삭제되면 중복·누락이 생기거나 전체 수가 잠시 맞지 않을 수 있다.
         */
        get: operations["list"];
        put?: never;
        /**
         * 댓글 작성
         * @description 로그인한 활성 회원이 방송에 댓글을 쓴다. 방송 상태(READY·LIVE·INTERRUPTED·ENDED)와 관계없이 쓸 수 있다. 작성자는 인증 정보로 정하고 요청 본문에 받지 않는다. expectedMemberId는 화면이 보여 준 회원과 로그인한 회원이 같은지 비교하는 데만 쓴다. 응답은 저장된 값이며 Location 헤더는 없다.
         */
        post: operations["create_1"];
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/broadcasts/{broadcastId}/comments/{commentId}": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get?: never;
        put?: never;
        post?: never;
        /**
         * 댓글 삭제
         * @description 작성자가 댓글을 논리 삭제한다. 삭제되지 않은 방송이면 방송 상태와 관계없다. 작성자가 이미 삭제한 댓글을 다시 삭제하면 아무것도 바꾸지 않고 성공한다. 방송 소유자는 다른 회원의 댓글을 삭제할 수 없다.
         */
        delete: operations["delete_1"];
        options?: never;
        head?: never;
        /**
         * 댓글 수정
         * @description 작성자가 본문을 바꾼다. 삭제되지 않은 방송이면 방송 상태와 관계없다. 정규화한 본문이 같으면 아무것도 바꾸지 않고 성공한다. 요청에 버전을 받지 않으므로 오래된 화면에서 나중에 저장하면 앞선 수정을 덮어쓸 수 있다. 응답은 저장된 값이다.
         */
        patch: operations["edit"];
        trace?: never;
    };
    "/api/v1/broadcasts/{broadcastId}/donations": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        /**
         * 방송별 후원 목록 조회
         * @description 누구나 조회할 수 있다. 확정된 후원을 최신순으로 주고, 환불되거나 부분 취소된 후원은 뺀다. 응답의 nextCursor를 다음 요청의 cursor로 넘기면 이어지는 페이지를 받는다. 페이지마다 따로 조회하므로 그 사이의 변경이 반영된다. 새 후원이 들어와도 이미 받은 후원은 다시 나오지 않으며, 새 후원은 처음부터 다시 조회해야 보인다. 전체 건수는 합계 조회로 확인한다.
         */
        get: operations["listDonations"];
        put?: never;
        post?: never;
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/broadcasts/{broadcastId}/donations/summary": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        /**
         * 방송별 후원 합계 조회
         * @description 누구나 조회할 수 있다. 목록과 같은 기준의 후원을 모두 더한 금액과 건수다. 목록과 따로 조회하므로 그 사이의 변경으로 잠시 다를 수 있다.
         */
        get: operations["summarizeDonations"];
        put?: never;
        post?: never;
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/broadcasts/{broadcastId}/recording/status": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        /**
         * 내 방송의 녹화 상태
         * @description 방송자가 자기 방송의 녹화 상태와 이유를 조회한다. 다른 회원에게는 녹화가 있는지도 알리지 않는다. 응답은 캐시하지 않는다(Cache-Control: no-store).
         */
        get: operations["getRecordingStatus"];
        put?: never;
        post?: never;
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/broadcasts/{broadcastId}/recordings": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        /**
         * 방송의 다시보기
         * @description 방송 하나의 공개된 다시보기를 조회한다. 로그인하지 않아도 된다. 없거나 아직 공개하지 않았거나 만료됐으면 빈 목록이다. 방송자가 탈퇴했어도 빈 목록이며, 전체 수에는 들어 있을 수 있다.
         */
        get: operations["listBroadcastRecordings"];
        put?: never;
        post?: never;
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/broadcasts/{id}": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        /**
         * 방송 상세
         * @description 누구나 조회할 수 있다. 상태와 서버 기준 재연결 마감 시각을 돌려준다. 없는 방송과 삭제된 방송은 모두 404다.
         */
        get: operations["getDetail"];
        put?: never;
        post?: never;
        /**
         * 방송 삭제
         * @description 본인의 READY·ENDED 방송을 논리 삭제한다. LIVE·INTERRUPTED는 409다. 없는 방송과 이미 삭제된 방송은 404, 존재하는 타인 방송은 상태와 관계없이 403이다. 경쟁 충돌은 409이며 자동 재시도하지 않는다.
         */
        delete: operations["delete"];
        options?: never;
        head?: never;
        /**
         * 방송 수정
         * @description 본인의 삭제되지 않은 방송은 모든 상태에서 제목·설명을 수정할 수 있다. 제목은 필수이고 설명 생략·null·공백은 기존 설명 삭제다. 정규화 후 값이 같으면 204이며 수정 시각·버전을 유지한다. 경쟁 충돌은 409이며 자동 재시도하지 않는다.
         */
        patch: operations["update"];
        trace?: never;
    };
    "/api/v1/broadcasts/{id}/reconnect": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get?: never;
        put?: never;
        /**
         * 재연결
         * @description 본인의 INTERRUPTED 방송에 재연결 마감 전까지 새 송출 세션을 만들고, 송출 준비와 같은 형식으로 1회용 송출 자격증명과 WHIP 송출 주소를 돌려준다. 이 요청은 방송을 LIVE로 바꾸지 않고, 새 송출이 확인되면 LIVE가 된다. 마감은 자격증명 만료와 별개이며 송출 연결 때와 송출 확인 때 다시 확인한다. 끊김을 감지하기 전(LIVE)에는 거부되므로 INTERRUPTED가 된 뒤 다시 요청한다.
         */
        post: operations["reconnect"];
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/broadcasts/{id}/start": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get?: never;
        put?: never;
        /**
         * 송출 준비
         * @description 본인의 READY 방송에 송출 세션을 만들고 1회용 송출 자격증명과 WHIP 송출 주소를 돌려준다. 자격증명은 이 응답에만 있고(Cache-Control: no-store) 서버는 해시만 저장한다. 만료(기본 300초) 전에 한 번 송출 연결을 시작할 수 있다. 이 요청은 방송을 LIVE로 바꾸지 않는다. 송출 연결 전 세션이 있으면 그 세션을 닫고 새로 만든다.
         */
        post: operations["start"];
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/broadcasts/{id}/stop": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get?: never;
        put?: never;
        /**
         * 종료
         * @description 본인의 LIVE·INTERRUPTED 방송을 ENDED로 바꾸고 남은 송출 연결을 끊는다. 이미 ENDED여도 200이며 남은 연결을 다시 끊는다. 송출 연결을 끊지 못해도 방송은 ENDED로 남고 mediaStopped가 false이므로, 그때는 다시 요청한다.
         */
        post: operations["stop"];
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/broadcasts/{id}/stream": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        /**
         * 재생 정보
         * @description 누구나 조회할 수 있다. 방송이 있으면 상태와 관계없이 200이고, WHEP 재생 주소는 LIVE·INTERRUPTED일 때만 준다. 주소가 있어도 실제 재생 가능을 보장하지 않는다.
         */
        get: operations["getPlayback"];
        put?: never;
        post?: never;
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/broadcasts/{id}/stream/status": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        /**
         * 송출 상태
         * @description 누구나 조회할 수 있다. 방송 상태와 송출 확인 여부(publishConfirmed)를 돌려준다. publishConfirmed는 서버에 기록된 유효 송출 세션이 ACTIVE인지만 뜻하고 실제 연결·재생 가능 여부를 보장하지 않는다. 두 값은 일시적으로 다를 수 있다.
         */
        get: operations["getStreamStatus"];
        put?: never;
        post?: never;
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/broadcasts/{id}/viewers": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        /**
         * 시청자 수
         * @description 누구나 조회할 수 있다. 연결이 성립한 시청(WHEP) 연결 수이고 사람 수가 아니다. 채팅 접속자 수와 별개다. 서버가 짧게 캐시하므로 연결·종료가 늦게 반영될 수 있다. LIVE·INTERRUPTED가 아닌 방송은 0이고, 미디어 서버에서 집계할 수 없으면 viewerCount가 null이다(오류 응답이 아니다).
         */
        get: operations["getViewerCount"];
        put?: never;
        post?: never;
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/donations/orders": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get?: never;
        put?: never;
        /**
         * 후원 주문 생성
         * @description 로그인한 활성 회원이 방송 중(LIVE)인 다른 회원의 방송에 후원 주문을 만든다. 결제는 아직 일어나지 않는다. 후원자는 인증 정보, 수신자는 방송 소유자로 정하고 요청 본문에 받지 않는다. 같은 clientRequestId로 같은 내용을 다시 보내면 방송이 끝났거나 주문이 만료·취소됐어도 기존 주문을 200으로 돌려주고 새로 만들지 않는다. 회원마다 정해진 시간 동안 생성 요청 수를 제한한다(다시 보낸 요청과 거부된 요청도 센다).
         */
        post: operations["createOrder"];
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/donations/orders/{orderId}": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        /**
         * 내 후원 주문 조회
         * @description 후원자가 자신의 주문을 조회한다. 결제 가능 시간이 지난 PENDING은 EXPIRED로 준다.
         */
        get: operations["getOrder"];
        put?: never;
        post?: never;
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/donations/orders/{orderId}/cancel": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get?: never;
        put?: never;
        /**
         * 결제 포기
         * @description 후원자가 결제하지 않은 자신의 주문을 취소한다. 결제 가능 시간이 남은 PENDING만 취소되고, 이미 취소한 주문은 그대로 돌려준다. 결제가 끝난 후원의 환불이 아니다.
         */
        post: operations["cancelOrder"];
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/donations/orders/{orderId}/confirm": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get?: never;
        put?: never;
        /**
         * 결제 승인
         * @description 결제창에서 인증을 마친 후원자가 자신의 주문을 결제하고 후원을 확정한다. 결제 금액은 서버에 저장된 주문 금액이다. 같은 요청을 다시 보내도 결제와 후원은 한 번만 일어난다. 결제사 응답을 기다리므로 1분 넘게 걸릴 수 있다. 주문을 만든 뒤 방송이 끝났어도 승인한다.
         */
        post: operations["confirmOrder"];
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/members/me": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        /**
         * 내 정보 조회
         * @description 로그인한 회원 본인의 정보를 돌려준다. 요청마다 계정 상태를 다시 확인한다: 사용이 중지된 계정이면 이 로그인 세션을 폐기하고 인증 쿠키를 지운 뒤 403, 회원이 없으면 세션을 폐기하고 인증 쿠키를 지운 뒤 401이다.
         */
        get: operations["getMyProfile"];
        put?: never;
        post?: never;
        delete?: never;
        options?: never;
        head?: never;
        /**
         * 닉네임 수정
         * @description 로그인한 회원 본인의 닉네임을 바꾸고 바뀐 내 정보를 돌려준다. 닉네임만 바꿀 수 있다(2~20자, 중복 허용). 계정 상태 처리는 내 정보 조회와 같다.
         */
        patch: operations["changeNickname"];
        trace?: never;
    };
    "/api/v1/members/me/password": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get?: never;
        /**
         * 비밀번호 변경
         * @description LOCAL 회원이 현재 비밀번호를 확인받고 비밀번호를 바꾼다. 성공하면 이 브라우저의 로그인은 유지되고(쿠키·CSRF 토큰 그대로) 같은 회원의 다른 로그인 세션은 모두 폐기된다. 현재 비밀번호를 10번 연속 틀리면 15분 동안 바꿀 수 없다. 계정 상태 처리는 내 정보 조회와 같다.
         */
        put: operations["changePassword"];
        post?: never;
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/members/me/sessions/revoke-all": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get?: never;
        put?: never;
        /**
         * 모든 기기 로그아웃
         * @description 이 브라우저를 포함해 로그인한 모든 기기의 로그인 세션을 폐기하고, 진행 중인 로그인 OTP를 무효로 한다. 비밀번호 재설정 링크는 그대로다. 성공하면 Access·Refresh·OTP Challenge 쿠키를 지우고 CSRF 토큰을 새로 만든다. 이미 OTP 확인을 마치고 완료 중인 로그인까지 취소하지는 않는다. 요청 본문 expectedMemberId(필수)에 화면이 확인한 회원 ID를 보낸다. 로그인한 회원과 다르면 아무것도 바꾸지 않고 409이며 쿠키·CSRF 토큰은 그대로다.
         */
        post: operations["logoutAll"];
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/members/me/withdrawal": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get?: never;
        put?: never;
        /**
         * 회원 탈퇴
         * @description 본인 확인 뒤 탈퇴한다. 비밀번호로 가입한 회원은 password(현재 비밀번호, 10번 연속 틀리면 비밀번호 변경과 함께 15분 차단), Google로 가입한 회원은 otp(탈퇴 인증 번호)를 하나만 보낸다. 탈퇴하면 개인정보가 즉시 익명화되고 모든 기기의 로그인·진행 중인 인증이 폐기되며, 같은 이메일로 새로 가입할 수 있다(다른 회원). 성공하면 Access·Refresh·OTP Challenge 쿠키를 지우고 CSRF 토큰을 새로 만든다. 마지막 관리자는 탈퇴할 수 없다. 요청 본문 expectedMemberId(필수)에 화면이 확인한 회원 ID를 보낸다. 로그인한 회원과 다르면 아무것도 바꾸지 않고 409이며 쿠키·CSRF 토큰은 그대로다.
         */
        post: operations["withdraw"];
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/members/me/withdrawal/otp": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get?: never;
        put?: never;
        /**
         * 탈퇴 인증 번호 받기
         * @description Google로 가입한 회원이 탈퇴 본인 확인용 4자리 인증 번호를 현재 이메일로 받는다. 인증 번호는 5분 동안, 이 로그인 세션에서만 쓸 수 있고 새로 받으면 이전 번호는 무효다. 발급 간격(60초)·횟수 제한은 로그인 인증 번호와 함께 센다. 비밀번호로 가입한 회원은 쓸 수 없다(비밀번호로 탈퇴). 계정 상태 처리는 내 정보 조회와 같다. 요청 본문 expectedMemberId(필수)에 화면이 확인한 회원 ID를 보낸다. 로그인한 회원과 다르면 아무것도 바꾸지 않고 409이며 쿠키·CSRF 토큰은 그대로다.
         */
        post: operations["issueWithdrawalOtp"];
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/recordings": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        /**
         * 다시보기 목록
         * @description 공개된 다시보기를 최근에 끝난 방송부터 조회한다. 로그인하지 않아도 된다. 삭제된 방송과 탈퇴한 방송자의 다시보기는 페이지를 읽은 뒤 뺀다. 그래서 전체 수(totalElements)와 전체 페이지 수에는 빠진 항목이 들어 있고, items가 size보다 적거나 비어도 뒤 페이지가 있을 수 있다. 끝까지 읽었는지는 totalPages로 판단한다.
         */
        get: operations["listRecordings"];
        put?: never;
        post?: never;
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/recordings/{recordingId}": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        /**
         * 다시보기 상세
         * @description 다시보기 하나와 타임라인을 조회한다. 로그인하지 않아도 된다. 타임라인은 영상 위치를 실제 시각으로 바꾸는 데 쓴다.
         */
        get: operations["getRecording"];
        put?: never;
        post?: never;
        /**
         * 다시보기 삭제
         * @description 방송자가 다시보기만 지운다. 방송·채팅·댓글은 그대로다. 방송이 끝났으면 처리 중이거나 보류·실패·만료된 녹화도 지울 수 있고 되돌릴 수 없다. 지운 즉시 조회와 새 재생 URL 발급을 막고 영상 파일은 나중에 지운다. 이미 발급한 URL은 파일이 지워지거나 만료될 때까지 쓸 수 있다.
         */
        delete: operations["deleteRecording"];
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/recordings/{recordingId}/playback": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        /**
         * 재생 URL 발급
         * @description 영상을 재생할 서명 URL을 발급한다. 로그인하지 않아도 된다. 부를 때마다 볼 수 있는지와 파일이 있는지를 확인한다. URL은 최대 1시간 유효하고 다시보기 만료를 넘지 않는다. 방송이 삭제되거나 방송자가 탈퇴하면 새 URL은 발급하지 않지만, 이미 발급한 URL은 만료될 때까지 쓸 수 있다. 응답은 캐시하지 않는다(Cache-Control: no-store).
         */
        get: operations["issuePlaybackUrl"];
        put?: never;
        post?: never;
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
}
export type webhooks = Record<string, never>;
export interface components {
    schemas: {
        /** @description 관리자 회원 목록 한 페이지(memberId 내림차순) */
        AdminMemberPageResponse: {
            /** @description 이 페이지의 회원 */
            items: components["schemas"]["AdminMemberResponse"][];
            /**
             * Format: int32
             * @description 페이지 번호(0부터)
             * @example 0
             */
            page: number;
            /**
             * Format: int32
             * @description 페이지 크기(1~100)
             * @example 20
             */
            size: number;
            /**
             * Format: int64
             * @description 조건에 맞는 전체 회원 수
             * @example 41
             */
            totalElements: number;
            /**
             * Format: int32
             * @description 전체 페이지 수
             * @example 3
             */
            totalPages: number;
        };
        /** @description 관리자가 보는 회원 정보 */
        AdminMemberResponse: {
            /**
             * @description 계정 상태
             * @example ACTIVE
             * @enum {string}
             */
            accountStatus: "PENDING" | "ACTIVE" | "DISABLED" | "WITHDRAWN";
            /**
             * @description 계정 유형
             * @example LOCAL
             * @enum {string}
             */
            accountType: "LOCAL" | "GOOGLE";
            /**
             * Format: date-time
             * @description 가입 시각(UTC)
             * @example 2026-11-29T08:00:00Z
             */
            createdAt: string;
            /**
             * @description 이메일
             * @example tester@example.com
             */
            email: string;
            /**
             * @description 이메일 확인 여부
             * @example true
             */
            emailVerified: boolean;
            /**
             * Format: int64
             * @description 회원 ID
             * @example 1
             */
            memberId: number;
            /**
             * @description 닉네임
             * @example 테스터
             */
            nickname: string;
            /**
             * @description 회원 역할
             * @example USER
             * @enum {string}
             */
            role: "USER" | "ADMIN";
            /**
             * Format: date-time
             * @description 마지막 변경 시각(UTC)
             * @example 2026-11-29T08:00:00Z
             */
            updatedAt: string;
            /**
             * @description 로그인 아이디. GOOGLE 회원은 null
             * @example tester01
             */
            username: string | null;
        };
        /** @description 회원 역할 변경 요청(대상은 ACTIVE·DISABLED 회원) */
        AdminRoleChangeRequest: {
            /**
             * @description 사유(필수, 1~200자). 감사 이력에 남는다
             * @example 운영 담당 지정
             */
            reason: string;
            /**
             * @description 바꿀 역할: USER 또는 ADMIN
             * @example ADMIN
             * @enum {string}
             */
            role: "USER" | "ADMIN";
        };
        /** @description 회원 정지(ACTIVE→DISABLED)·해제(DISABLED→ACTIVE) 요청 */
        AdminStatusChangeRequest: {
            /**
             * @description 사유(필수, 1~200자). 감사 이력에 남는다
             * @example 운영 정책 위반
             */
            reason: string;
            /**
             * @description 바꿀 계정 상태: DISABLED(정지) 또는 ACTIVE(해제)
             * @example DISABLED
             * @enum {string}
             */
            status: "PENDING" | "ACTIVE" | "DISABLED" | "WITHDRAWN";
        };
        /** @description 방송 생성 요청 */
        BroadcastCreateRequest: {
            /**
             * @description 설명(선택). 앞뒤 공백을 제거한 뒤 최대 500자, 비면 null. 줄바꿈·탭 외 제어·서식 문자 불가
             * @example Spring Boot 프로젝트 개발 방송
             */
            description?: string;
            /**
             * Format: int64
             * @description 화면이 확인한 회원 ID(로그인한 회원과 같아야 한다, BC-D077). 비교에만 쓰고 소유자를 정하지 않는다
             * @example 1
             */
            expectedMemberId: number;
            /**
             * @description 제목. 앞뒤 공백을 제거한 뒤 1~150자, 제어·서식 문자 불가
             * @example 개발 라이브
             */
            title: string;
        };
        /** @description 방송 상세 */
        BroadcastResponse: {
            /**
             * Format: date-time
             * @description 등록 시각
             */
            createdAt: string;
            /**
             * @description 설명(없으면 null)
             * @example Spring Boot 프로젝트 개발 방송
             */
            description: string | null;
            /**
             * Format: date-time
             * @description 종료 시각
             */
            endedAt: string | null;
            /**
             * Format: int64
             * @description 방송 ID
             * @example 10
             */
            id: number;
            /**
             * Format: date-time
             * @description 최근 비정상 중단 시각
             */
            interruptedAt: string | null;
            /**
             * Format: int64
             * @description 방송자 회원 ID
             * @example 3
             */
            ownerId: number;
            /**
             * @description 방송자 닉네임(탈퇴 회원은 member가 정한 표시값)
             * @example 개발자
             */
            ownerNickname: string;
            /**
             * Format: date-time
             * @description 서버 기준 재연결 마감 시각. 비정상 중단 때 정해지고 재연결하면 비며, 중단 상태에서 종료하면 ENDED에도 남는다. 재연결은 status가 INTERRUPTED이고 이 시각 전일 때만 가능하다
             */
            reconnectDeadlineAt: string | null;
            /**
             * Format: date-time
             * @description 최초 시작 시각(READY면 null)
             */
            startedAt: string | null;
            /**
             * @description 방송 상태
             * @enum {string}
             */
            status: "READY" | "LIVE" | "INTERRUPTED" | "ENDED";
            /**
             * @description 제목
             * @example 개발 라이브
             */
            title: string;
        };
        /** @description 방송 수정 요청. 제목은 필수이고 설명을 생략하거나 null·공백으로 보내면 기존 설명을 삭제한다. */
        BroadcastUpdateRequest: {
            /** @description 설명. 생략·null·공백이면 기존 설명 삭제. 앞뒤 공백 제거 후 최대 500자, 줄바꿈·탭 외 제어·서식 문자 불가 */
            description?: string;
            /**
             * @description 제목(필수). 앞뒤 공백 제거 후 1~150자, 제어·서식 문자 불가
             * @example 개발 라이브
             */
            title: string;
        };
        /** @description 채팅 접속자 수 */
        ChatConnectionCountResponse: {
            /**
             * Format: int64
             * @description 방송 ID
             * @example 10
             */
            broadcastId: number;
            /**
             * Format: int64
             * @description 채팅을 구독 중인 연결 수(사람 수가 아니다). 지금 집계할 수 없으면 null이며 0과 다르다
             * @example 42
             */
            connectionCount: number | null;
        };
        /** @description 채팅 기록 한 페이지. 기본·before 조회는 messageId 내림차순(최신 먼저), after 조회는 오름차순 */
        ChatHistoryResponse: {
            /**
             * @description 같은 방향으로 메시지가 더 있는지
             * @example true
             */
            hasNext: boolean;
            /** @description 이 페이지의 메시지 */
            items: components["schemas"]["ChatMessageResponse"][];
            /**
             * Format: int64
             * @description 같은 방향 다음 페이지 요청의 before 또는 after 값. hasNext가 거짓이면 null
             * @example 972
             */
            nextCursor: number | null;
        };
        /** @description 채팅 메시지 */
        ChatMessageResponse: {
            /**
             * Format: int64
             * @description 방송 ID
             * @example 10
             */
            broadcastId: number;
            /**
             * @description 본문. 메시지 없는 후원만 null이다
             * @example 안녕하세요!
             */
            content: string | null;
            /**
             * Format: date-time
             * @description 생성 시각(UTC)
             * @example 2026-11-17T01:00:00Z
             */
            createdAt: string;
            /**
             * Format: int64
             * @description 후원 금액(원). TEXT는 null이다
             * @example 5000
             */
            donationAmount: number | null;
            /**
             * Format: int64
             * @description 메시지 ID. 화면 중복 제거와 커서 기준
             * @example 1001
             */
            messageId: number;
            /**
             * @description 메시지 유형. TEXT는 회원이 보낸 메시지, DONATION은 후원 메시지
             * @example TEXT
             * @enum {string}
             */
            messageType: "TEXT" | "DONATION";
            /**
             * Format: int64
             * @description 작성자 회원 ID. 후원 메시지는 공개하지 않아 null이다
             * @example 3
             */
            senderId: number | null;
            /**
             * @description 작성자 닉네임(조회 시점의 현재 닉네임, CH-D009)
             * @example 시청자01
             */
            senderNickname: string;
        };
        /** @description 댓글 작성 요청 */
        CommentCreateRequest: {
            /**
             * @description 본문. 개행을 \n으로 통일하고 앞뒤 공백을 지운 뒤 1~1000자(유니코드 문자 기준). 개행·탭 외 제어 문자, 공백·서식 문자만 있는 본문은 불가
             * @example 방송 잘 봤습니다!
             */
            content: string;
            /**
             * Format: int64
             * @description 화면이 보여 준 회원 ID(로그인한 회원과 같아야 한다). 비교에만 쓰고 작성자를 정하지 않는다
             * @example 1
             */
            expectedMemberId: number;
        };
        /** @description 댓글 목록 한 페이지(작성 시각 내림차순, 같으면 ID 내림차순) */
        CommentPageResponse: {
            /** @description 이 페이지의 댓글 */
            items: components["schemas"]["CommentResponse"][];
            /**
             * Format: int32
             * @description 페이지 번호(0부터)
             * @example 0
             */
            page: number;
            /**
             * Format: int32
             * @description 페이지 크기(1~100)
             * @example 20
             */
            size: number;
            /**
             * Format: int64
             * @description 이 방송의 삭제되지 않은 댓글 수
             * @example 3
             */
            totalElements: number;
            /**
             * Format: int32
             * @description 전체 페이지 수
             * @example 1
             */
            totalPages: number;
        };
        /** @description 댓글 */
        CommentResponse: {
            /**
             * Format: int64
             * @description 작성자 회원 ID
             * @example 3
             */
            authorId: number;
            /**
             * @description 작성자 닉네임
             * @example 시청자01
             */
            authorNickname: string;
            /**
             * Format: int64
             * @description 방송 ID
             * @example 10
             */
            broadcastId: number;
            /**
             * @description 정규화해 저장한 본문. HTML로 해석하지 않는 일반 텍스트다
             * @example 방송 잘 봤습니다!
             */
            content: string;
            /**
             * Format: date-time
             * @description 작성 시각(UTC)
             * @example 2026-11-17T01:00:00.123456Z
             */
            createdAt: string;
            /**
             * Format: int64
             * @description 댓글 ID
             * @example 100
             */
            id: number;
            /**
             * Format: date-time
             * @description 수정 시각(UTC)
             * @example 2026-11-17T01:00:00.123456Z
             */
            updatedAt: string;
        };
        /** @description 댓글 수정 요청 */
        CommentUpdateRequest: {
            /**
             * @description 새 본문. 작성과 같은 규칙이다: 개행을 \n으로 통일하고 앞뒤 공백을 지운 뒤 1~1000자(유니코드 문자 기준). 개행·탭 외 제어 문자, 공백·서식 문자만 있는 본문은 불가
             * @example 방송 정말 잘 봤습니다!
             */
            content: string;
        };
        CsrfToken: {
            headerName?: string;
            parameterName?: string;
            token?: string;
        };
        /** @description 결제 승인 요청 */
        DonationConfirmRequest: {
            /**
             * Format: int64
             * @description 결제창이 돌려준 금액(원, 정수). 주문 금액과 같아야 한다
             * @example 5000
             */
            amount: number;
            /**
             * @description 결제창이 돌려준 결제 키. 공백·제어 문자 없이 200자 이하
             * @example tgen_20261224170000abcd1
             */
            paymentKey: string;
        };
        /** @description 후원 주문 생성 요청 */
        DonationOrderCreateRequest: {
            /**
             * Format: int64
             * @description 후원 금액(원, 정수)
             * @example 5000
             */
            amount: number;
            /**
             * Format: int64
             * @description 방송 ID
             * @example 10
             */
            broadcastId: number;
            /**
             * Format: uuid
             * @description 주문 시도마다 클라이언트가 만드는 UUID. 같은 시도를 다시 보낼 때는 같은 값을 쓴다
             * @example 0b9f8a1e-7c55-4d0e-9a8f-1c2d3e4f5a6b
             */
            clientRequestId: string;
            /**
             * Format: int64
             * @description 화면이 보여 준 회원 ID(로그인한 회원과 같아야 한다). 비교에만 쓰고 후원자를 정하지 않는다
             * @example 1
             */
            expectedMemberId: number;
            /**
             * @description 후원 메시지(선택). 앞뒤 공백을 지운 뒤 300자(유니코드 문자 기준) 이하. 개행·탭 등 제어 문자는 불가. 공백·서식 문자만 있으면 메시지가 없는 것으로 본다
             * @example 방송 잘 보고 있어요!
             */
            message?: string | null;
        };
        /** @description 후원 주문 */
        DonationOrderResponse: {
            /**
             * Format: int64
             * @description 후원 금액(원)
             * @example 5000
             */
            amount: number;
            /**
             * Format: int64
             * @description 방송 ID
             * @example 10
             */
            broadcastId: number;
            /**
             * Format: date-time
             * @description 생성 시각(UTC)
             * @example 2026-12-24T01:00:00.123456Z
             */
            createdAt: string;
            /**
             * Format: date-time
             * @description 결제 가능 기한(UTC). 이 시각부터 만료다
             * @example 2026-12-24T01:30:00.123456Z
             */
            expiresAt: string;
            /** @description 정규화해 저장한 메시지(없으면 null). HTML로 해석하지 않는 일반 텍스트다 */
            message: string | null;
            /**
             * Format: uuid
             * @description 주문 ID. 결제창에 그대로 넘긴다
             * @example 7d3c2f0e-5b1a-4c8d-9e6f-0a1b2c3d4e5f
             */
            orderId: string;
            /**
             * @description 주문 상태. 결제 가능 시간이 지난 PENDING은 EXPIRED로 준다
             * @example PENDING
             * @enum {string}
             */
            status: "PENDING" | "APPROVING" | "COMPLETED" | "FAILED" | "CANCELED" | "EXPIRED" | "UNKNOWN" | "REFUNDED";
        };
        /** @description 방송의 공개 후원 합계 */
        DonationSummaryResponse: {
            /**
             * Format: int64
             * @description 후원 건수. 없으면 0
             * @example 12
             */
            donationCount: number;
            /**
             * Format: int64
             * @description 전체 금액(원). 후원이 없으면 0
             * @example 150000
             */
            totalAmount: number;
        };
        /** @description 예상 회원 확인 요청 */
        ExpectedMemberRequest: {
            /**
             * Format: int64
             * @description 화면이 확인한 회원 ID(로그인한 회원과 같아야 한다)
             * @example 1
             */
            expectedMemberId: number;
        };
        /** @description 로그인 1차 인증(아이디·비밀번호) 요청 */
        LoginRequest: {
            /**
             * @description 비밀번호
             * @example correct horse battery staple
             */
            password: string;
            /**
             * @description 아이디
             * @example tester01
             */
            username: string;
        };
        /** @description 로그인 완료 */
        LoginSuccessResponse: {
            /**
             * Format: date-time
             * @description Access Token 만료 시각(UTC)
             */
            accessTokenExpiresAt: string;
            /**
             * Format: int64
             * @description 회원 ID
             */
            memberId: number;
            /**
             * @description 회원 역할
             * @example USER
             */
            role: string;
        };
        /** @description 로그인한 회원 본인의 정보 */
        MemberProfileResponse: {
            /**
             * @description 계정 상태
             * @example ACTIVE
             * @enum {string}
             */
            accountStatus: "PENDING" | "ACTIVE" | "DISABLED" | "WITHDRAWN";
            /**
             * @description 계정 유형
             * @example LOCAL
             * @enum {string}
             */
            accountType: "LOCAL" | "GOOGLE";
            /**
             * @description 이메일
             * @example tester@example.com
             */
            email: string;
            /**
             * @description 이메일 확인 여부
             * @example true
             */
            emailVerified: boolean;
            /**
             * Format: int64
             * @description 회원 ID
             * @example 1
             */
            memberId: number;
            /**
             * @description 닉네임
             * @example 테스터
             */
            nickname: string;
            /**
             * @description 회원 역할
             * @example USER
             * @enum {string}
             */
            role: "USER" | "ADMIN";
            /**
             * @description 로그인 아이디. GOOGLE 회원은 null
             * @example tester01
             */
            username: string | null;
        };
        /** @description 내 방송 한 페이지(등록 시각 내림차순, 같으면 ID 내림차순) */
        MyBroadcastPageResponse: {
            /** @description 이 페이지의 방송 */
            items: components["schemas"]["MyBroadcastResponse"][];
            /**
             * Format: int32
             * @description 페이지 번호(0부터)
             * @example 0
             */
            page: number;
            /**
             * Format: int32
             * @description 페이지 크기(1~100)
             * @example 20
             */
            size: number;
            /**
             * Format: int64
             * @description 논리 삭제되지 않은 내 방송 수
             * @example 3
             */
            totalElements: number;
            /**
             * Format: int32
             * @description 전체 페이지 수
             * @example 1
             */
            totalPages: number;
        };
        /** @description 내 방송 항목 */
        MyBroadcastResponse: {
            /**
             * Format: date-time
             * @description 등록 시각
             */
            createdAt: string;
            /** @description 설명(없으면 null) */
            description: string | null;
            /**
             * Format: date-time
             * @description 종료 시각
             */
            endedAt: string | null;
            /**
             * Format: int64
             * @description 방송 ID
             * @example 10
             */
            id: number;
            /**
             * Format: date-time
             * @description 최근 비정상 중단 시각
             */
            interruptedAt: string | null;
            /**
             * Format: int64
             * @description 방송자 회원 ID(본인)
             * @example 3
             */
            ownerId: number;
            /**
             * Format: date-time
             * @description 서버 기준 재연결 마감 시각. 비정상 중단 때 정해지고 재연결하면 비며, 중단 상태에서 종료하면 ENDED에도 남는다. 재연결은 status가 INTERRUPTED이고 이 시각 전일 때만 가능하다
             */
            reconnectDeadlineAt: string | null;
            /**
             * Format: date-time
             * @description 최초 시작 시각(READY면 null)
             */
            startedAt: string | null;
            /**
             * @description 방송 상태
             * @enum {string}
             */
            status: "READY" | "LIVE" | "INTERRUPTED" | "ENDED";
            /**
             * @description 제목
             * @example 개발 라이브
             */
            title: string;
        };
        /** @description 닉네임 수정 요청 */
        NicknameUpdateRequest: {
            /**
             * Format: int64
             * @description 화면이 확인한 회원 ID(로그인한 회원과 같아야 한다, MB-D055)
             * @example 1
             */
            expectedMemberId: number;
            /**
             * @description 새 닉네임. 2~20자(code point), 중복 허용, 제어·서식 문자 금지
             * @example 새 닉네임
             */
            nickname: string;
        };
        /** @description OTP 확인 대기 */
        OtpRequiredResponse: {
            /**
             * Format: date-time
             * @description OTP 만료 시각(UTC)
             */
            otpExpiresAt: string;
            /**
             * @description 항상 OTP_REQUIRED
             * @example OTP_REQUIRED
             */
            status: string;
        };
        /** @description 이메일 OTP 확인 요청 */
        OtpVerifyRequest: {
            /**
             * @description 이메일로 받은 4자리 인증 번호
             * @example 0420
             */
            code: string;
        };
        /** @description 비밀번호 변경 요청 */
        PasswordChangeRequest: {
            /**
             * @description 현재 비밀번호
             * @example correct horse battery staple
             */
            currentPassword: string;
            /**
             * @description 새 비밀번호. NFC 기준 10~30자, 아이디·서비스 이름 파생어와 유출 비밀번호는 쓸 수 없다
             * @example a brand new secret 9
             */
            newPassword: string;
        };
        /** @description 비밀번호 재설정 확정 */
        PasswordResetConfirmRequest: {
            /**
             * @description 새 비밀번호. NFC 기준 10~30자, 아이디·서비스 이름 파생어와 유출 비밀번호는 쓸 수 없다
             * @example a brand new secret 9
             */
            newPassword: string;
            /**
             * @description 재설정 링크의 토큰(43자 Base64url)
             * @example q3k5Y1mQ8e2Xr9WbVt0LcN4hJ6sAzUoPiK7gD1fE2rT
             */
            token: string;
        };
        /** @description 비밀번호 재설정 요청 */
        PasswordResetRequest: {
            /**
             * Format: email
             * @description 가입한 이메일
             * @example tester01@example.com
             */
            email: string;
        };
        /** @description RFC 9457 ProblemDetail + 확장 필드 code·errors (docs/policy.md G-D003) */
        ProblemDetail: {
            /** @description 기계용 오류 코드(예: AUTH_UNAUTHENTICATED) */
            code?: string;
            /** @description 사용자에게 보여 줄 설명 */
            detail?: string;
            /** @description 요청 검증 오류(400일 때) */
            errors?: {
                /** @description 값이 잘못된 요청 필드 */
                field?: string;
                /** @description 검증 실패 이유 */
                message?: string;
            }[];
            /** @description 요청 경로 */
            instance?: string;
            /**
             * Format: int32
             * @description HTTP 상태 코드
             */
            status?: number;
            /** @description HTTP 상태 요약 */
            title?: string;
            /** @description 문제 유형 URI */
            type?: string;
        };
        /** @description 공개 방송 목록 한 페이지(LIVE 먼저, 같은 상태는 시작 시각 내림차순, 같으면 ID 내림차순) */
        PublicBroadcastPageResponse: {
            /** @description 이 페이지의 방송 */
            items: components["schemas"]["PublicBroadcastResponse"][];
            /**
             * Format: int32
             * @description 페이지 번호(0부터)
             * @example 0
             */
            page: number;
            /**
             * Format: int32
             * @description 페이지 크기(1~100)
             * @example 20
             */
            size: number;
            /**
             * Format: int64
             * @description 조건에 맞는 공개 방송 수
             * @example 3
             */
            totalElements: number;
            /**
             * Format: int32
             * @description 전체 페이지 수
             * @example 1
             */
            totalPages: number;
        };
        /** @description 공개 방송 목록 항목 */
        PublicBroadcastResponse: {
            /**
             * Format: date-time
             * @description 등록 시각
             */
            createdAt: string;
            /**
             * Format: date-time
             * @description 종료 시각(공개 목록에서는 늘 null)
             */
            endedAt: string | null;
            /**
             * Format: int64
             * @description 방송 ID
             * @example 10
             */
            id: number;
            /**
             * Format: date-time
             * @description 최근 비정상 중단 시각
             */
            interruptedAt: string | null;
            /**
             * Format: int64
             * @description 방송자 회원 ID
             * @example 3
             */
            ownerId: number;
            /**
             * @description 방송자 닉네임
             * @example 방송자
             */
            ownerNickname: string;
            /**
             * Format: date-time
             * @description 서버 기준 재연결 마감 시각. INTERRUPTED일 때 있고, 재연결은 이 시각 전일 때만 가능하다
             */
            reconnectDeadlineAt: string | null;
            /**
             * Format: date-time
             * @description 최초 시작 시각
             */
            startedAt: string;
            /**
             * @description 방송 상태. 공개 목록에는 LIVE·INTERRUPTED만 나온다
             * @enum {string}
             */
            status: "READY" | "LIVE" | "INTERRUPTED" | "ENDED";
            /**
             * @description 제목
             * @example 개발 라이브
             */
            title: string;
        };
        /** @description 공개 후원 목록 한 페이지(확정 시각 내림차순, 같으면 후원 ID 내림차순) */
        PublicDonationPageResponse: {
            /**
             * @description 다음 페이지가 있는지
             * @example true
             */
            hasNext: boolean;
            /** @description 이 페이지의 후원 */
            items: components["schemas"]["PublicDonationResponse"][];
            /**
             * @description 다음 페이지 요청의 cursor. 해석하지 않고 그대로 보낸다. hasNext가 거짓이면 null
             * @example djE6MTc5ODE4NTYwMDEyMzQ1NjoxMDA
             */
            nextCursor: string | null;
        };
        /** @description 공개 후원 */
        PublicDonationResponse: {
            /**
             * Format: int64
             * @description 후원 금액(원)
             * @example 5000
             */
            amount: number;
            /**
             * Format: date-time
             * @description 후원이 확정된 시각(UTC)
             * @example 2026-12-25T08:00:00.123456Z
             */
            completedAt: string;
            /**
             * Format: int64
             * @description 후원 ID
             * @example 100
             */
            donationId: number;
            /**
             * @description 조회 시점의 후원자 닉네임. 회원 데이터를 찾을 수 없으면 "알 수 없는 회원"
             * @example 시청자01
             */
            donorNickname: string;
            /** @description 후원 메시지(없으면 null). HTML로 해석하지 않는 일반 텍스트다 */
            message: string | null;
        };
        /** @description 다시보기 상세 */
        RecordingDetailResponse: {
            /**
             * Format: int64
             * @description 방송 ID
             * @example 10
             */
            broadcastId: number;
            /**
             * Format: int64
             * @description 영상 길이(밀리초)
             * @example 3600000
             */
            durationMs: number;
            /**
             * Format: date-time
             * @description 방송 종료 시각
             */
            endedAt: string;
            /**
             * Format: date-time
             * @description 만료 시각(방송 종료 30일 뒤). 이 시각부터 볼 수 없다
             */
            expiresAt: string;
            /**
             * Format: int64
             * @description 녹화 ID
             * @example 1
             */
            id: number;
            /**
             * Format: int64
             * @description 방송자 회원 ID
             * @example 3
             */
            ownerId: number;
            /**
             * @description 방송자 닉네임
             * @example 방송자
             */
            ownerNickname: string;
            /** @description 일부 녹화. true면 방송 도중 녹화가 멈춰 방송의 뒷부분이 없다 */
            partial: boolean;
            /**
             * Format: date-time
             * @description 방송 시작 시각
             */
            startedAt: string;
            /** @description 영상 위치와 실제 시각의 대응. 영상 위치순이다 */
            timeline: components["schemas"]["RecordingTimelineSection"][];
            /**
             * @description 방송 제목
             * @example Spring Boot 방송
             */
            title: string;
        };
        /** @description 다시보기 목록 한 페이지(방송 종료 시각 내림차순, 같으면 녹화 ID 내림차순) */
        RecordingPageResponse: {
            /** @description 이 페이지의 다시보기. size보다 적거나 비어도 뒤 페이지가 있을 수 있다 */
            items: components["schemas"]["RecordingResponse"][];
            /**
             * Format: int32
             * @description 페이지 번호(0부터)
             * @example 0
             */
            page: number;
            /**
             * Format: int32
             * @description 페이지 크기(1~100)
             * @example 20
             */
            size: number;
            /**
             * Format: int64
             * @description 전체 수. 목록에서 빠진 삭제된 방송과 탈퇴한 방송자의 다시보기도 센다
             * @example 3
             */
            totalElements: number;
            /**
             * Format: int32
             * @description 전체 페이지 수. 마지막 페이지인지는 items가 아니라 이 값으로 판단한다
             * @example 1
             */
            totalPages: number;
        };
        /** @description 재생 URL */
        RecordingPlaybackResponse: {
            /**
             * Format: date-time
             * @description URL의 만료 시각(최대 1시간 뒤이고 다시보기 만료를 넘지 않는다). 이어서 보려면 새로 발급받는다
             */
            expiresAt: string;
            /** @description 영상의 서명 URL. 만료 전까지 Range 요청으로 재생할 수 있다 */
            url: string;
        };
        /** @description 다시보기 */
        RecordingResponse: {
            /**
             * Format: int64
             * @description 방송 ID
             * @example 10
             */
            broadcastId: number;
            /**
             * Format: int64
             * @description 영상 길이(밀리초)
             * @example 3600000
             */
            durationMs: number;
            /**
             * Format: date-time
             * @description 방송 종료 시각
             */
            endedAt: string;
            /**
             * Format: date-time
             * @description 만료 시각(방송 종료 30일 뒤). 이 시각부터 볼 수 없다
             */
            expiresAt: string;
            /**
             * Format: int64
             * @description 녹화 ID
             * @example 1
             */
            id: number;
            /**
             * Format: int64
             * @description 방송자 회원 ID
             * @example 3
             */
            ownerId: number;
            /**
             * @description 방송자 닉네임
             * @example 방송자
             */
            ownerNickname: string;
            /** @description 일부 녹화. true면 방송 도중 녹화가 멈춰 방송의 뒷부분이 없다 */
            partial: boolean;
            /**
             * Format: date-time
             * @description 방송 시작 시각
             */
            startedAt: string;
            /**
             * @description 방송 제목
             * @example Spring Boot 방송
             */
            title: string;
        };
        /** @description 방송자가 보는 녹화 상태 */
        RecordingStatusResponse: {
            /**
             * Format: int64
             * @description 방송 ID
             * @example 10
             */
            broadcastId: number;
            /**
             * Format: date-time
             * @description 만료 시각. status가 PUBLISHED나 EXPIRED일 때만 있다
             */
            expiresAt: string | null;
            /**
             * @description 공개를 보류한 이유. status가 WITHHELD일 때만 있다. LOST(영상이나 음성이 빠졌거나 파일이 손상됨), UNDETERMINED(검사했지만 빈 시간의 원인을 알 수 없음), UNSUPPORTED_TRACKS(병합할 수 없는 트랙), BOUNDARY_UNKNOWN(녹화를 멈추기 전에 시작한 것이 확실한 파일이 없어 검사하지 않음)
             * @enum {string|null}
             */
            holdReason: "LOST" | "UNDETERMINED" | "UNSUPPORTED_TRACKS" | "BOUNDARY_UNKNOWN" | null;
            /**
             * Format: int64
             * @description 녹화 ID
             * @example 1
             */
            recordingId: number;
            /**
             * @description RECORDING(녹화 파일을 모으는 중. 방송이 끝난 뒤에도 잠시 이 상태일 수 있다), PROCESSING(처리 중이거나 아직 공개 조회에 나오지 않음), PUBLISHED(공개), EXPIRED(만료), WITHHELD(공개 보류), UNAVAILABLE(볼 수 있는 녹화가 없음), FAILED(처리 실패. 자동으로 다시 처리하면 PROCESSING으로 바뀔 수 있다), DELETED(방송자가 다시보기를 삭제함. 다른 상태로 돌아가지 않는다). 공개한 뒤 유실이 확인되면 PUBLISHED가 WITHHELD로 바뀔 수 있다
             * @enum {string}
             */
            status: "RECORDING" | "PROCESSING" | "PUBLISHED" | "EXPIRED" | "WITHHELD" | "UNAVAILABLE" | "FAILED" | "DELETED";
            /**
             * @description 녹화를 멈췄거나 허용하지 않은 이유. 없으면 null
             * @enum {string|null}
             */
            stopReason: "DURATION_LIMIT" | "SIZE_LIMIT" | "DISK_LOW" | "DISK_UNKNOWN" | "UNSUPPORTED_CODEC" | "STORAGE_LIMIT" | null;
        };
        /** @description 영상의 한 구간. 끊긴 동안은 영상에 없으므로 구간마다 실제 시각을 따로 계산한다 */
        RecordingTimelineSection: {
            /**
             * Format: date-time
             * @description videoStartMs의 실제 시각
             */
            startedAt: string;
            /**
             * Format: int64
             * @description 구간이 끝나는 영상 위치(밀리초). 이 위치는 다음 구간에 속한다
             * @example 60000
             */
            videoEndMs: number;
            /**
             * Format: int64
             * @description 구간이 시작하는 영상 위치(밀리초)
             * @example 0
             */
            videoStartMs: number;
        };
        /** @description 일반 회원가입 요청 */
        SignupRequest: {
            /**
             * Format: email
             * @description 이메일(소문자로 저장)
             * @example tester@example.com
             */
            email: string;
            /**
             * @description 닉네임. 2~20자(code point), 중복 허용, 제어·서식 문자 금지
             * @example 테스터
             */
            nickname: string;
            /**
             * @description 비밀번호. 10~30자(NFC 정규화 뒤 code point 기준), 구성 규칙 없음, 공백 허용
             * @example correct horse battery staple
             */
            password: string;
            /**
             * @description 비밀번호 확인
             * @example correct horse battery staple
             */
            passwordConfirm: string;
            /**
             * @description 로그인 아이디. 영문 소문자·숫자·_ 4~20자(대문자는 소문자로 바꾼다)
             * @example tester01
             */
            username: string;
        };
        /** @description 회원가입 결과. 토큰은 발급하지 않는다(MB-D003) */
        SignupResponse: {
            /**
             * @description 계정 상태. 가입 직후는 PENDING
             * @example PENDING
             * @enum {string}
             */
            accountStatus: "PENDING" | "ACTIVE" | "DISABLED" | "WITHDRAWN";
            /**
             * Format: int64
             * @description 회원 ID
             * @example 1
             */
            memberId: number;
        };
        /** @description 재생 정보 */
        StreamPlaybackResponse: {
            /**
             * Format: int64
             * @description 방송 ID
             * @example 10
             */
            broadcastId: number;
            /**
             * @description WHEP 재생 주소. LIVE·INTERRUPTED일 때만 있고 READY·ENDED면 null이다. 주소가 있어도 실제 재생 가능을 보장하지 않으며, INTERRUPTED에서 계속 연결을 시도하라는 뜻이 아니다
             * @example https://localhost:8443/live/0123456789abcdef0123456789abcdef/whep
             */
            playbackUrl: string | null;
            /**
             * @description 방송 상태
             * @enum {string}
             */
            status: "READY" | "LIVE" | "INTERRUPTED" | "ENDED";
        };
        /** @description 송출 준비 결과 */
        StreamStartResponse: {
            /**
             * Format: int64
             * @description 방송 ID
             * @example 10
             */
            broadcastId: number;
            /**
             * Format: date-time
             * @description 자격증명 만료 시각(이 시각 이후 송출 연결을 시작할 수 없다)
             * @example 2026-12-10T12:05:00Z
             */
            credentialExpiresAt: string;
            /**
             * @description 1회용 송출 자격증명(WHIP Authorization: Bearer 값). 다시 조회할 수 없다
             * @example k3J8vQ2mX9pL4sT7wY1zB6nC0dF5gH8jR2uV9xA3eE
             */
            publishCredential: string;
            /**
             * @description WHIP 송출 주소. 경로에 송출 경로 식별자가 들어간다
             * @example https://192.168.0.10:8443/live/0123456789abcdef0123456789abcdef/whip
             */
            publishUrl: string;
            /**
             * Format: uuid
             * @description 송출 세션 ID
             * @example 3f2b8c1e-7a4d-4e5f-9b6a-1c2d3e4f5a6b
             */
            streamSessionId: string;
        };
        /** @description 송출 상태 */
        StreamStatusResponse: {
            /**
             * Format: int64
             * @description 방송 ID
             * @example 10
             */
            broadcastId: number;
            /** @description 서버에 기록된 유효 송출 세션이 ACTIVE(송출 확인됨)인지. 실제 연결·재생 가능 여부를 보장하지 않는다. 방송 상태와 일시적으로 다를 수 있다(예: LIVE인데 false) */
            publishConfirmed: boolean;
            /**
             * @description 방송 상태
             * @enum {string}
             */
            status: "READY" | "LIVE" | "INTERRUPTED" | "ENDED";
        };
        /** @description 종료 결과 */
        StreamStopResponse: {
            /**
             * Format: int64
             * @description 방송 ID
             * @example 10
             */
            broadcastId: number;
            /** @description 끊어야 할 송출 연결의 종료를 모두 확인했는지(대상이 없어도 true). false면 방송은 끝났지만 송출이 남아 있을 수 있으므로 다시 요청한다. true여도 모든 시청자의 재생이 즉시 멈추는 것은 보장하지 않는다 */
            mediaStopped: boolean;
            /**
             * @description 방송 상태. 항상 ENDED
             * @example ENDED
             * @enum {string}
             */
            status: "READY" | "LIVE" | "INTERRUPTED" | "ENDED";
        };
        /** @description 시청자 수 */
        ViewerCountResponse: {
            /**
             * Format: int64
             * @description 방송 ID
             * @example 10
             */
            broadcastId: number;
            /**
             * Format: int32
             * @description 연결이 성립한 시청(WHEP) 연결 수. 사람 수가 아니다(한 사람이 탭 두 개면 2). 짧은 캐시로 늦게 반영될 수 있다. LIVE·INTERRUPTED가 아닌 방송은 0이고 이 0은 남은 연결의 종료를 보장하지 않는다. 집계할 수 없으면 null이다
             * @example 3
             */
            viewerCount: number | null;
        };
        /** @description 탈퇴 인증 번호 발송됨 */
        WithdrawalOtpResponse: {
            /**
             * Format: date-time
             * @description 인증 번호 만료 시각(UTC)
             */
            otpExpiresAt: string;
        };
        /** @description 회원 탈퇴 요청. password와 otp 중 하나만 보낸다 */
        WithdrawalRequest: {
            /**
             * Format: int64
             * @description 화면이 확인한 회원 ID(로그인한 회원과 같아야 한다, MB-D048)
             * @example 1
             */
            expectedMemberId: number;
            /**
             * @description 메일로 받은 4자리 탈퇴 인증 번호(GOOGLE 회원)
             * @example 0420
             */
            otp?: string;
            /**
             * @description 현재 비밀번호(LOCAL 회원)
             * @example correct horse battery staple
             */
            password?: string;
        };
    };
    responses: never;
    parameters: never;
    requestBodies: never;
    headers: never;
    pathItems: never;
}
export type $defs = Record<string, never>;
export interface operations {
    search: {
        parameters: {
            query?: {
                /** @description 페이지 번호(0부터, 기본 0) */
                page?: number;
                /** @description 페이지 크기(1~100, 기본 20) */
                size?: number;
                /** @description 계정 상태 */
                status?: "PENDING" | "ACTIVE" | "DISABLED" | "WITHDRAWN";
                /** @description 회원 역할 */
                role?: "USER" | "ADMIN";
                /** @description 계정 유형 */
                accountType?: "LOCAL" | "GOOGLE";
                /** @description username 접두어 */
                username?: string;
                /** @description 이메일 접두어 */
                email?: string;
            };
            header?: never;
            path?: never;
            cookie?: never;
        };
        requestBody?: never;
        responses: {
            /** @description 회원 목록 한 페이지 */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "*/*": components["schemas"]["AdminMemberPageResponse"];
                };
            };
            /** @description page·size·검색어·필터 값 오류. code=COMMON_INVALID_INPUT */
            400: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/problem+json": components["schemas"]["ProblemDetail"];
                };
            };
            /** @description 인증 없음·세션 만료. code=AUTH_UNAUTHENTICATED */
            401: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/problem+json": components["schemas"]["ProblemDetail"];
                };
            };
            /** @description ADMIN 아님. code=AUTH_ACCESS_DENIED */
            403: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/problem+json": components["schemas"]["ProblemDetail"];
                };
            };
            /** @description 인증 저장소 장애. code=AUTH_SESSION_STORE_UNAVAILABLE */
            503: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/problem+json": components["schemas"]["ProblemDetail"];
                };
            };
        };
    };
    get: {
        parameters: {
            query?: never;
            header?: never;
            path: {
                /** @description 회원 ID */
                memberId: number;
            };
            cookie?: never;
        };
        requestBody?: never;
        responses: {
            /** @description 회원 정보 */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "*/*": components["schemas"]["AdminMemberResponse"];
                };
            };
            /** @description 인증 없음·세션 만료. code=AUTH_UNAUTHENTICATED */
            401: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/problem+json": components["schemas"]["ProblemDetail"];
                };
            };
            /** @description ADMIN 아님. code=AUTH_ACCESS_DENIED */
            403: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/problem+json": components["schemas"]["ProblemDetail"];
                };
            };
            /** @description 회원 없음. code=MEMBER_NOT_FOUND */
            404: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/problem+json": components["schemas"]["ProblemDetail"];
                };
            };
            /** @description 인증 저장소 장애. code=AUTH_SESSION_STORE_UNAVAILABLE */
            503: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/problem+json": components["schemas"]["ProblemDetail"];
                };
            };
        };
    };
    changeRole: {
        parameters: {
            query?: never;
            header?: never;
            path: {
                /** @description 회원 ID */
                memberId: number;
            };
            cookie?: never;
        };
        requestBody: {
            content: {
                "application/json": components["schemas"]["AdminRoleChangeRequest"];
            };
        };
        responses: {
            /** @description 변경 후 회원 정보 */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "*/*": components["schemas"]["AdminMemberResponse"];
                };
            };
            /** @description role·reason 오류. code=COMMON_INVALID_INPUT */
            400: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/problem+json": components["schemas"]["ProblemDetail"];
                };
            };
            /** @description 인증 없음·세션 만료. code=AUTH_UNAUTHENTICATED */
            401: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/problem+json": components["schemas"]["ProblemDetail"];
                };
            };
            /** @description CSRF 실패(code=AUTH_CSRF_INVALID) 또는 ADMIN 아님(code=AUTH_ACCESS_DENIED) */
            403: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/problem+json": components["schemas"]["ProblemDetail"];
                };
            };
            /** @description 회원 없음. code=MEMBER_NOT_FOUND */
            404: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/problem+json": components["schemas"]["ProblemDetail"];
                };
            };
            /** @description PENDING 대상·같은 값(code=MEMBER_ADMIN_TRANSITION_NOT_ALLOWED), 자기 자신 강등(code=MEMBER_ADMIN_SELF_CHANGE_FORBIDDEN), 마지막 관리자 강등(code=MEMBER_LAST_ADMIN_PROTECTED), 다른 관리자 변경과 겹침(code=MEMBER_ADMIN_CHANGE_CONFLICT) */
            409: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/problem+json": components["schemas"]["ProblemDetail"];
                };
            };
            /** @description 처리 결과 확인 불가. code=COMMON_INTERNAL_ERROR */
            500: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/problem+json": components["schemas"]["ProblemDetail"];
                };
            };
            /** @description 인증 저장소 장애(변경 없음). code=AUTH_SESSION_STORE_UNAVAILABLE */
            503: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/problem+json": components["schemas"]["ProblemDetail"];
                };
            };
        };
    };
    changeStatus: {
        parameters: {
            query?: never;
            header?: never;
            path: {
                /** @description 회원 ID */
                memberId: number;
            };
            cookie?: never;
        };
        requestBody: {
            content: {
                "application/json": components["schemas"]["AdminStatusChangeRequest"];
            };
        };
        responses: {
            /** @description 변경 후 회원 정보 */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "*/*": components["schemas"]["AdminMemberResponse"];
                };
            };
            /** @description status·reason 오류. code=COMMON_INVALID_INPUT */
            400: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/problem+json": components["schemas"]["ProblemDetail"];
                };
            };
            /** @description 인증 없음·세션 만료. code=AUTH_UNAUTHENTICATED */
            401: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/problem+json": components["schemas"]["ProblemDetail"];
                };
            };
            /** @description CSRF 실패(code=AUTH_CSRF_INVALID) 또는 ADMIN 아님(code=AUTH_ACCESS_DENIED) */
            403: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/problem+json": components["schemas"]["ProblemDetail"];
                };
            };
            /** @description 회원 없음. code=MEMBER_NOT_FOUND */
            404: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/problem+json": components["schemas"]["ProblemDetail"];
                };
            };
            /** @description PENDING 대상·같은 값(code=MEMBER_ADMIN_TRANSITION_NOT_ALLOWED), 자기 자신 정지(code=MEMBER_ADMIN_SELF_CHANGE_FORBIDDEN), 마지막 관리자 정지(code=MEMBER_LAST_ADMIN_PROTECTED), 다른 관리자 변경과 겹침(code=MEMBER_ADMIN_CHANGE_CONFLICT) */
            409: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/problem+json": components["schemas"]["ProblemDetail"];
                };
            };
            /** @description 처리 결과 확인 불가. code=COMMON_INTERNAL_ERROR */
            500: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/problem+json": components["schemas"]["ProblemDetail"];
                };
            };
            /** @description 인증 저장소 장애(변경 없음). code=AUTH_SESSION_STORE_UNAVAILABLE */
            503: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/problem+json": components["schemas"]["ProblemDetail"];
                };
            };
        };
    };
    csrf: {
        parameters: {
            query: {
                csrfToken: components["schemas"]["CsrfToken"];
            };
            header?: never;
            path?: never;
            cookie?: never;
        };
        requestBody?: never;
        responses: {
            /** @description XSRF-TOKEN 쿠키 발급, 본문 없음 */
            204: {
                headers: {
                    [name: string]: unknown;
                };
                content?: never;
            };
        };
    };
    login: {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        requestBody: {
            content: {
                "application/json": components["schemas"]["LoginRequest"];
            };
        };
        responses: {
            /** @description OTP 확인 대기. Set-Cookie: __Host-yhs_otp */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["OtpRequiredResponse"];
                };
            };
            /** @description 요청 형식 오류. code=COMMON_INVALID_INPUT */
            400: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/problem+json": components["schemas"]["ProblemDetail"];
                };
            };
            /** @description 아이디 또는 비밀번호 불일치. code=AUTH_LOGIN_FAILED */
            401: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/problem+json": components["schemas"]["ProblemDetail"];
                };
            };
            /** @description 사용 중지 계정(code=MEMBER_ACCOUNT_DISABLED) 또는 CSRF 실패(code=AUTH_CSRF_INVALID) */
            403: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/problem+json": components["schemas"]["ProblemDetail"];
                };
            };
            /** @description 로그인 실패 차단(code=AUTH_LOGIN_TEMPORARILY_BLOCKED), OTP 발급 제한(code=AUTH_OTP_RATE_LIMITED), IP 요청 초과(code=COMMON_TOO_MANY_REQUESTS) */
            429: {
                headers: {
                    /** @description 다시 시도할 수 있을 때까지 초 */
                    "Retry-After"?: unknown;
                    [name: string]: unknown;
                };
                content: {
                    "application/problem+json": components["schemas"]["ProblemDetail"];
                };
            };
            /** @description 메일 발송 실패(code=MEMBER_OTP_DELIVERY_UNAVAILABLE), 인증 저장소 장애(code=AUTH_SESSION_STORE_UNAVAILABLE·COMMON_RATE_LIMIT_UNAVAILABLE) */
            503: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/problem+json": components["schemas"]["ProblemDetail"];
                };
            };
        };
    };
    logout: {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: {
                /** @description Refresh Token */
                "__Secure-yhs_rt"?: string;
            };
        };
        requestBody?: never;
        responses: {
            /** @description 로그아웃 완료. Set-Cookie: 인증 쿠키 삭제(Max-Age=0), XSRF-TOKEN */
            204: {
                headers: {
                    [name: string]: unknown;
                };
                content?: never;
            };
            /** @description CSRF 실패. code=AUTH_CSRF_INVALID */
            403: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/problem+json": components["schemas"]["ProblemDetail"];
                };
            };
            /** @description 인증 저장소 장애. code=AUTH_SESSION_STORE_UNAVAILABLE */
            503: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/problem+json": components["schemas"]["ProblemDetail"];
                };
            };
        };
    };
    resendOtp: {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: {
                /** @description OTP Challenge */
                "__Host-yhs_otp"?: string;
            };
        };
        requestBody?: never;
        responses: {
            /** @description 새 OTP 발송 */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["OtpRequiredResponse"];
                };
            };
            /** @description Challenge 없음·만료·교체(다시 로그인). code=AUTH_OTP_CHALLENGE_INVALID */
            401: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/problem+json": components["schemas"]["ProblemDetail"];
                };
            };
            /** @description CSRF 실패. code=AUTH_CSRF_INVALID */
            403: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/problem+json": components["schemas"]["ProblemDetail"];
                };
            };
            /** @description OTP 발급 제한(code=AUTH_OTP_RATE_LIMITED) 또는 IP 요청 초과(code=COMMON_TOO_MANY_REQUESTS) */
            429: {
                headers: {
                    /** @description 다시 시도할 수 있을 때까지 초 */
                    "Retry-After"?: unknown;
                    [name: string]: unknown;
                };
                content: {
                    "application/problem+json": components["schemas"]["ProblemDetail"];
                };
            };
            /** @description 메일 발송 실패(code=MEMBER_OTP_DELIVERY_UNAVAILABLE) 또는 저장소 장애 */
            503: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/problem+json": components["schemas"]["ProblemDetail"];
                };
            };
        };
    };
    verifyOtp: {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: {
                /** @description OTP Challenge */
                "__Host-yhs_otp"?: string;
                /** @description 이전 로그인의 Refresh Token(있으면 그 세션을 폐기) */
                "__Secure-yhs_rt"?: string;
            };
        };
        requestBody: {
            content: {
                "application/json": components["schemas"]["OtpVerifyRequest"];
            };
        };
        responses: {
            /** @description 로그인 완료. Set-Cookie: __Host-yhs_at, __Secure-yhs_rt, XSRF-TOKEN */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["LoginSuccessResponse"];
                };
            };
            /** @description OTP 형식 오류(숫자 4자리). code=COMMON_INVALID_INPUT */
            400: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/problem+json": components["schemas"]["ProblemDetail"];
                };
            };
            /** @description OTP 불일치(code=AUTH_OTP_MISMATCH), OTP 만료·시도 소진(code=AUTH_OTP_EXPIRED, 재발송 필요), Challenge 무효(code=AUTH_OTP_CHALLENGE_INVALID, 다시 로그인), 가입 24시간 경과(code=AUTH_LOGIN_FAILED) */
            401: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/problem+json": components["schemas"]["ProblemDetail"];
                };
            };
            /** @description 사용 중지 계정(code=MEMBER_ACCOUNT_DISABLED) 또는 CSRF 실패(code=AUTH_CSRF_INVALID) */
            403: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/problem+json": components["schemas"]["ProblemDetail"];
                };
            };
            /** @description 24시간 OTP 실패 합산 초과(code=AUTH_OTP_RATE_LIMITED) 또는 IP 요청 초과(code=COMMON_TOO_MANY_REQUESTS) */
            429: {
                headers: {
                    /** @description 다시 시도할 수 있을 때까지 초 */
                    "Retry-After"?: unknown;
                    [name: string]: unknown;
                };
                content: {
                    "application/problem+json": components["schemas"]["ProblemDetail"];
                };
            };
            /** @description 인증 저장소 장애. 인증 쿠키를 발급하지 않는다 */
            503: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/problem+json": components["schemas"]["ProblemDetail"];
                };
            };
        };
    };
    requestPasswordReset: {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        requestBody: {
            content: {
                "application/json": components["schemas"]["PasswordResetRequest"];
            };
        };
        responses: {
            /** @description 접수됨(본문 없음) */
            202: {
                headers: {
                    [name: string]: unknown;
                };
                content?: never;
            };
            /** @description 이메일 형식 오류. code=COMMON_INVALID_INPUT, errors[] */
            400: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/problem+json": components["schemas"]["ProblemDetail"];
                };
            };
            /** @description CSRF 실패. code=AUTH_CSRF_INVALID */
            403: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/problem+json": components["schemas"]["ProblemDetail"];
                };
            };
            /** @description IP 요청 초과. code=COMMON_TOO_MANY_REQUESTS */
            429: {
                headers: {
                    /** @description 다시 시도할 수 있을 때까지 초 */
                    "Retry-After"?: unknown;
                    [name: string]: unknown;
                };
                content: {
                    "application/problem+json": components["schemas"]["ProblemDetail"];
                };
            };
            /** @description 요청 제한 저장소 장애. code=COMMON_RATE_LIMIT_UNAVAILABLE */
            503: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/problem+json": components["schemas"]["ProblemDetail"];
                };
            };
        };
    };
    confirmPasswordReset: {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        requestBody: {
            content: {
                "application/json": components["schemas"]["PasswordResetConfirmRequest"];
            };
        };
        responses: {
            /** @description 변경됨 */
            204: {
                headers: {
                    [name: string]: unknown;
                };
                content?: never;
            };
            /** @description 토큰 없음·만료·사용됨(code=MEMBER_PASSWORD_RESET_TOKEN_INVALID), 새 비밀번호 정책 위반(code=COMMON_INVALID_INPUT, errors[] field=newPassword), 유출 비밀번호(code=MEMBER_PASSWORD_BREACHED) */
            400: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/problem+json": components["schemas"]["ProblemDetail"];
                };
            };
            /** @description CSRF 실패. code=AUTH_CSRF_INVALID */
            403: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/problem+json": components["schemas"]["ProblemDetail"];
                };
            };
            /** @description IP 요청 초과. code=COMMON_TOO_MANY_REQUESTS */
            429: {
                headers: {
                    /** @description 다시 시도할 수 있을 때까지 초 */
                    "Retry-After"?: unknown;
                    [name: string]: unknown;
                };
                content: {
                    "application/problem+json": components["schemas"]["ProblemDetail"];
                };
            };
            /** @description 저장 결과를 확인할 수 없는 서버 오류. code=COMMON_INTERNAL_ERROR */
            500: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/problem+json": components["schemas"]["ProblemDetail"];
                };
            };
            /** @description 인증 저장소 장애(code=AUTH_SESSION_STORE_UNAVAILABLE·COMMON_RATE_LIMIT_UNAVAILABLE) 또는 유출 비밀번호 확인 불가(code=MEMBER_PASSWORD_CHECK_UNAVAILABLE) */
            503: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/problem+json": components["schemas"]["ProblemDetail"];
                };
            };
        };
    };
    refresh: {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: {
                /** @description Refresh Token */
                "__Secure-yhs_rt"?: string;
            };
        };
        requestBody?: never;
        responses: {
            /** @description 연장 완료. Set-Cookie: __Host-yhs_at, __Secure-yhs_rt */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["LoginSuccessResponse"];
                };
            };
            /** @description Refresh Token 없음·모르는 토큰·만료·재사용, 회원 없음·PENDING. code=AUTH_REFRESH_INVALID(다시 로그인). Access·Refresh 쿠키 삭제 */
            401: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/problem+json": components["schemas"]["ProblemDetail"];
                };
            };
            /** @description 사용 중지 계정(code=MEMBER_ACCOUNT_DISABLED, 쿠키 삭제) 또는 CSRF 실패(code=AUTH_CSRF_INVALID, 쿠키 유지) */
            403: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/problem+json": components["schemas"]["ProblemDetail"];
                };
            };
            /** @description IP 요청 초과(code=COMMON_TOO_MANY_REQUESTS). 쿠키 유지 */
            429: {
                headers: {
                    /** @description 다시 시도할 수 있을 때까지 초 */
                    "Retry-After"?: unknown;
                    [name: string]: unknown;
                };
                content: {
                    "application/problem+json": components["schemas"]["ProblemDetail"];
                };
            };
            /** @description 회원 조회 장애 등 서버 오류(code=COMMON_INTERNAL_ERROR). 토큰을 바꾸지 않고 쿠키 유지 */
            500: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/problem+json": components["schemas"]["ProblemDetail"];
                };
            };
            /** @description 인증 저장소 장애(code=AUTH_SESSION_STORE_UNAVAILABLE·COMMON_RATE_LIMIT_UNAVAILABLE). 쿠키 유지 */
            503: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/problem+json": components["schemas"]["ProblemDetail"];
                };
            };
        };
    };
    signup: {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        requestBody: {
            content: {
                "application/json": components["schemas"]["SignupRequest"];
            };
        };
        responses: {
            /** @description 가입 완료(PENDING) */
            201: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["SignupResponse"];
                };
            };
            /** @description 입력 검증 실패(code=COMMON_INVALID_INPUT, errors[]에 필드별 이유) 또는 유출된 비밀번호(code=MEMBER_PASSWORD_BREACHED, errors[] 없음) */
            400: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/problem+json": components["schemas"]["ProblemDetail"];
                };
            };
            /** @description CSRF 토큰 없음·불일치. code=AUTH_CSRF_INVALID */
            403: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/problem+json": components["schemas"]["ProblemDetail"];
                };
            };
            /** @description 중복. code=MEMBER_USERNAME_DUPLICATE 또는 MEMBER_EMAIL_DUPLICATE */
            409: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/problem+json": components["schemas"]["ProblemDetail"];
                };
            };
            /** @description IP당 가입 요청 초과(기본 10분 20회, 설정값). code=COMMON_TOO_MANY_REQUESTS */
            429: {
                headers: {
                    /** @description 다시 시도할 수 있을 때까지 초 */
                    "Retry-After"?: unknown;
                    [name: string]: unknown;
                };
                content: {
                    "application/problem+json": components["schemas"]["ProblemDetail"];
                };
            };
            /** @description 유출 비밀번호 확인 불가(code=MEMBER_PASSWORD_CHECK_UNAVAILABLE) 또는 요청 제한 저장소 장애(code=COMMON_RATE_LIMIT_UNAVAILABLE) */
            503: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/problem+json": components["schemas"]["ProblemDetail"];
                };
            };
        };
    };
    getPublicList: {
        parameters: {
            query?: {
                /**
                 * @description 제목 검색어(선택). 앞뒤 공백을 제거한 뒤 비면 검색하지 않는다. 1~150자, 제어·서식 문자 불가
                 * @example 개발
                 */
                keyword?: string;
                /**
                 * @description 페이지 번호(0 이상, 기본 0). page×size가 2147483647을 넘으면 400
                 * @example 0
                 */
                page?: number;
                /**
                 * @description 페이지 크기(1~100, 기본 20)
                 * @example 20
                 */
                size?: number;
            };
            header?: never;
            path?: never;
            cookie?: never;
        };
        requestBody?: never;
        responses: {
            /** @description 공개 방송 한 페이지 */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "*/*": components["schemas"]["PublicBroadcastPageResponse"];
                };
            };
            /** @description 검색어 형식 오류 또는 page·size 범위 밖. code=COMMON_INVALID_INPUT */
            400: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/problem+json": components["schemas"]["ProblemDetail"];
                };
            };
            /** @description 방송 소유자 회원을 찾을 수 없음(데이터 손상, BC-D027). code=COMMON_INTERNAL_ERROR */
            500: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/problem+json": components["schemas"]["ProblemDetail"];
                };
            };
        };
    };
    create: {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        requestBody: {
            content: {
                "application/json": components["schemas"]["BroadcastCreateRequest"];
            };
        };
        responses: {
            /** @description 만든 방송 상세 */
            201: {
                headers: {
                    /** @description 만든 방송의 상세 경로(/api/v1/broadcasts/{id}) */
                    Location?: string;
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["BroadcastResponse"];
                };
            };
            /** @description 제목·설명·expectedMemberId 형식 오류(필드 없음 포함, code=COMMON_INVALID_INPUT, errors[]) 또는 본문 없음·JSON 오류·expectedMemberId가 정수 리터럴이 아님(code=COMMON_BAD_REQUEST) */
            400: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/problem+json": components["schemas"]["ProblemDetail"];
                };
            };
            /** @description 인증 없음·세션 만료. code=AUTH_UNAUTHENTICATED */
            401: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/problem+json": components["schemas"]["ProblemDetail"];
                };
            };
            /** @description 활성 회원이 아님(AUTH_ACCESS_DENIED) 또는 CSRF 실패(AUTH_CSRF_INVALID) */
            403: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/problem+json": components["schemas"]["ProblemDetail"];
                };
            };
            /** @description 회원 상태 변경과 경쟁해 확인 제한 시간 초과(code=BROADCAST_CHANGE_CONFLICT) 또는 화면이 확인한 회원과 로그인한 회원이 다름(code=MEMBER_EXPECTED_MEMBER_MISMATCH, BC-D077). 저장하지 않는다 */
            409: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/problem+json": components["schemas"]["ProblemDetail"];
                };
            };
            /** @description 방송 소유자 회원을 찾을 수 없음(데이터 손상, BC-D027). code=COMMON_INTERNAL_ERROR */
            500: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/problem+json": components["schemas"]["ProblemDetail"];
                };
            };
        };
    };
    getMine: {
        parameters: {
            query?: {
                /**
                 * @description 페이지 번호(0 이상, 기본 0). page×size가 2147483647을 넘으면 400
                 * @example 0
                 */
                page?: number;
                /**
                 * @description 페이지 크기(1~100, 기본 20)
                 * @example 20
                 */
                size?: number;
            };
            header?: never;
            path?: never;
            cookie?: never;
        };
        requestBody?: never;
        responses: {
            /** @description 내 방송 한 페이지 */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "*/*": components["schemas"]["MyBroadcastPageResponse"];
                };
            };
            /** @description page·size 범위 밖. code=COMMON_INVALID_INPUT */
            400: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/problem+json": components["schemas"]["ProblemDetail"];
                };
            };
            /** @description 인증 없음·세션 만료. code=AUTH_UNAUTHENTICATED */
            401: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/problem+json": components["schemas"]["ProblemDetail"];
                };
            };
        };
    };
    getHistory: {
        parameters: {
            query?: {
                /**
                 * @description 이 messageId보다 작은(더 오래된) 메시지만(선택, 1 이상). 없으면 최신부터
                 * @example 1001
                 */
                before?: number;
                /**
                 * @description 이 messageId보다 큰(더 새로운) 메시지만 오름차순으로(선택, 0 이상). before와 함께 쓸 수 없다. 가장 큰 messageId 이상이면 빈 목록
                 * @example 1001
                 */
                after?: number;
                /**
                 * @description createdAt이 이 시각 이후(같은 시각 포함)인 메시지부터(선택). Z로 끝나는 UTC 시각이고 초는 필수, 소수 초는 9자리까지다. 마이크로초 아래는 버린다. before·after와 함께 쓸 수 없다. 이후 메시지가 없으면 빈 목록
                 * @example 2026-12-27T08:10:00Z
                 */
                from?: string;
                /**
                 * @description 페이지 크기(1~100, 기본 30)
                 * @example 30
                 */
                size?: number;
            };
            header?: never;
            path: {
                /**
                 * @description 방송 ID
                 * @example 10
                 */
                broadcastId: number;
            };
            cookie?: never;
        };
        requestBody?: never;
        responses: {
            /** @description 채팅 기록 한 페이지 */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "*/*": components["schemas"]["ChatHistoryResponse"];
                };
            };
            /** @description size·before·after가 범위 밖·빈 값·숫자가 아님, from이 빈 값·다른 형식·없는 날짜나 시각임, 또는 before·after·from 중 둘 이상을 함께 씀. code=COMMON_INVALID_INPUT */
            400: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/problem+json": components["schemas"]["ProblemDetail"];
                };
            };
            /** @description 없는 방송 또는 삭제된 방송. code=BROADCAST_NOT_FOUND */
            404: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/problem+json": components["schemas"]["ProblemDetail"];
                };
            };
            /** @description 메시지 작성자 회원을 찾을 수 없음(데이터 손상, CH-D014). code=COMMON_INTERNAL_ERROR */
            500: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/problem+json": components["schemas"]["ProblemDetail"];
                };
            };
            /** @description from 조회의 동시 실행 한도 초과. from을 준 요청에만 나온다. 기다리지 않고 거부하며 잠시 뒤 다시 조회할 수 있다. 곧바로 되풀이하지 않는다. code=CHAT_HISTORY_BUSY */
            503: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/problem+json": components["schemas"]["ProblemDetail"];
                };
            };
        };
    };
    getConnectionCount: {
        parameters: {
            query?: never;
            header?: never;
            path: {
                /**
                 * @description 방송 ID
                 * @example 10
                 */
                broadcastId: number;
            };
            cookie?: never;
        };
        requestBody?: never;
        responses: {
            /** @description 채팅 접속자 수. 집계할 수 없으면 connectionCount가 null */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "*/*": components["schemas"]["ChatConnectionCountResponse"];
                };
            };
            /** @description 방송 ID가 범위 밖. code=COMMON_INVALID_INPUT */
            400: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/problem+json": components["schemas"]["ProblemDetail"];
                };
            };
            /** @description 없는 방송 또는 삭제된 방송. code=BROADCAST_NOT_FOUND */
            404: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/problem+json": components["schemas"]["ProblemDetail"];
                };
            };
        };
    };
    delete_2: {
        parameters: {
            query?: never;
            header?: never;
            path: {
                /**
                 * @description 방송 ID
                 * @example 10
                 */
                broadcastId: number;
                /**
                 * @description 지울 메시지 ID
                 * @example 1001
                 */
                messageId: number;
            };
            cookie?: never;
        };
        requestBody?: never;
        responses: {
            /** @description 삭제 성공 또는 이미 삭제된 메시지 */
            204: {
                headers: {
                    [name: string]: unknown;
                };
                content?: never;
            };
            /** @description 방송 ID·메시지 ID가 범위 밖. code=COMMON_INVALID_INPUT */
            400: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/problem+json": components["schemas"]["ProblemDetail"];
                };
            };
            /** @description 인증 없음·세션 만료. code=AUTH_UNAUTHENTICATED */
            401: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/problem+json": components["schemas"]["ProblemDetail"];
                };
            };
            /** @description 작성자도 방송 소유자도 아님(AUTH_ACCESS_DENIED) 또는 CSRF 실패(AUTH_CSRF_INVALID) */
            403: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/problem+json": components["schemas"]["ProblemDetail"];
                };
            };
            /** @description 없는 방송 또는 삭제된 방송(BROADCAST_NOT_FOUND), 없는 메시지·다른 방송의 메시지·보관기간이 지난 메시지(CHAT_MESSAGE_NOT_FOUND) */
            404: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/problem+json": components["schemas"]["ProblemDetail"];
                };
            };
            /** @description 인증 저장소 장애. code=AUTH_SESSION_STORE_UNAVAILABLE */
            503: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/problem+json": components["schemas"]["ProblemDetail"];
                };
            };
        };
    };
    list: {
        parameters: {
            query?: {
                /** @description 페이지 번호(0부터, 기본 0) */
                page?: number;
                /** @description 페이지 크기(1~100, 기본 20) */
                size?: number;
            };
            header?: never;
            path: {
                /** @description 방송 ID */
                broadcastId: number;
            };
            cookie?: never;
        };
        requestBody?: never;
        responses: {
            /** @description 댓글 한 페이지 */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["CommentPageResponse"];
                };
            };
            /** @description page·size 범위 위반 또는 page×size 초과(code=COMMON_INVALID_INPUT), 숫자가 아니거나 범위를 넘는 page·size, 범위를 넘는 방송 ID(code=COMMON_BAD_REQUEST) */
            400: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/problem+json": components["schemas"]["ProblemDetail"];
                };
            };
            /** @description 없는 방송 또는 삭제된 방송. code=BROADCAST_NOT_FOUND */
            404: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/problem+json": components["schemas"]["ProblemDetail"];
                };
            };
            /** @description 작성자를 회원에서 찾지 못함, 회원 조회 장애 등 서버 오류. code=COMMON_INTERNAL_ERROR */
            500: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/problem+json": components["schemas"]["ProblemDetail"];
                };
            };
        };
    };
    create_1: {
        parameters: {
            query?: never;
            header?: never;
            path: {
                /** @description 방송 ID */
                broadcastId: number;
            };
            cookie?: never;
        };
        requestBody: {
            content: {
                "application/json": components["schemas"]["CommentCreateRequest"];
            };
        };
        responses: {
            /** @description 저장된 댓글 */
            201: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["CommentResponse"];
                };
            };
            /** @description expectedMemberId 없음·0 이하(code=COMMON_INVALID_INPUT, errors[] field=expectedMemberId), 본문 규칙 위반(code=COMMON_INVALID_INPUT, errors[] field=content) 또는 본문 없음·JSON 오류·정수가 아닌 expectedMemberId·방송 ID 범위 초과(code=COMMON_BAD_REQUEST) */
            400: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/problem+json": components["schemas"]["ProblemDetail"];
                };
            };
            /** @description 인증 없음·세션 만료 또는 회원을 찾을 수 없음. code=AUTH_UNAUTHENTICATED */
            401: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/problem+json": components["schemas"]["ProblemDetail"];
                };
            };
            /** @description 활성 회원이 아님(AUTH_ACCESS_DENIED) 또는 CSRF 실패(AUTH_CSRF_INVALID) */
            403: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/problem+json": components["schemas"]["ProblemDetail"];
                };
            };
            /** @description 없는 방송 또는 삭제된 방송. code=BROADCAST_NOT_FOUND */
            404: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/problem+json": components["schemas"]["ProblemDetail"];
                };
            };
            /** @description expectedMemberId가 로그인한 회원과 다름. 저장되지 않고 쿠키도 바뀌지 않는다. code=MEMBER_EXPECTED_MEMBER_MISMATCH */
            409: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/problem+json": components["schemas"]["ProblemDetail"];
                };
            };
            /** @description 회원 조회·저장 장애 등 서버 오류. 저장되지 않는다. code=COMMON_INTERNAL_ERROR */
            500: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/problem+json": components["schemas"]["ProblemDetail"];
                };
            };
            /** @description 로그인 세션 저장소 장애. code=AUTH_SESSION_STORE_UNAVAILABLE */
            503: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/problem+json": components["schemas"]["ProblemDetail"];
                };
            };
        };
    };
    delete_1: {
        parameters: {
            query?: never;
            header?: never;
            path: {
                /** @description 방송 ID */
                broadcastId: number;
                /** @description 댓글 ID */
                commentId: number;
            };
            cookie?: never;
        };
        requestBody?: never;
        responses: {
            /** @description 삭제됨(이미 삭제된 댓글 포함) */
            204: {
                headers: {
                    [name: string]: unknown;
                };
                content?: never;
            };
            /** @description 방송 ID나 댓글 ID 범위 초과. code=COMMON_BAD_REQUEST */
            400: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/problem+json": components["schemas"]["ProblemDetail"];
                };
            };
            /** @description 인증 없음·세션 만료 또는 회원을 찾을 수 없음. code=AUTH_UNAUTHENTICATED */
            401: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/problem+json": components["schemas"]["ProblemDetail"];
                };
            };
            /** @description 활성 회원이 아니거나 작성자가 아님(AUTH_ACCESS_DENIED) 또는 CSRF 실패(AUTH_CSRF_INVALID) */
            403: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/problem+json": components["schemas"]["ProblemDetail"];
                };
            };
            /** @description 없거나 삭제된 방송(BROADCAST_NOT_FOUND), 없는 댓글 또는 다른 방송의 댓글(COMMENT_NOT_FOUND) */
            404: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/problem+json": components["schemas"]["ProblemDetail"];
                };
            };
            /** @description 다른 변경과 겹쳐 반영되지 않음. 최신 상태를 확인한 뒤 다시 요청한다. code=COMMENT_CHANGE_CONFLICT */
            409: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/problem+json": components["schemas"]["ProblemDetail"];
                };
            };
            /** @description 회원 조회·저장 장애 등 서버 오류. 변경되지 않는다. code=COMMON_INTERNAL_ERROR */
            500: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/problem+json": components["schemas"]["ProblemDetail"];
                };
            };
            /** @description 로그인 세션 저장소 장애. code=AUTH_SESSION_STORE_UNAVAILABLE */
            503: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/problem+json": components["schemas"]["ProblemDetail"];
                };
            };
        };
    };
    edit: {
        parameters: {
            query?: never;
            header?: never;
            path: {
                /** @description 방송 ID */
                broadcastId: number;
                /** @description 댓글 ID */
                commentId: number;
            };
            cookie?: never;
        };
        requestBody: {
            content: {
                "application/json": components["schemas"]["CommentUpdateRequest"];
            };
        };
        responses: {
            /** @description 저장된 댓글 */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["CommentResponse"];
                };
            };
            /** @description 본문 규칙 위반(code=COMMON_INVALID_INPUT, errors[] field=content) 또는 본문 없음·JSON 오류·방송 ID나 댓글 ID 범위 초과(code=COMMON_BAD_REQUEST) */
            400: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/problem+json": components["schemas"]["ProblemDetail"];
                };
            };
            /** @description 인증 없음·세션 만료 또는 회원을 찾을 수 없음. code=AUTH_UNAUTHENTICATED */
            401: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/problem+json": components["schemas"]["ProblemDetail"];
                };
            };
            /** @description 활성 회원이 아니거나 작성자가 아님(AUTH_ACCESS_DENIED) 또는 CSRF 실패(AUTH_CSRF_INVALID) */
            403: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/problem+json": components["schemas"]["ProblemDetail"];
                };
            };
            /** @description 없거나 삭제된 방송(BROADCAST_NOT_FOUND), 없거나 삭제된 댓글 또는 다른 방송의 댓글(COMMENT_NOT_FOUND) */
            404: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/problem+json": components["schemas"]["ProblemDetail"];
                };
            };
            /** @description 다른 변경과 겹쳐 반영되지 않음. 최신 상태를 확인한 뒤 다시 요청한다. code=COMMENT_CHANGE_CONFLICT */
            409: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/problem+json": components["schemas"]["ProblemDetail"];
                };
            };
            /** @description 회원 조회·저장 장애 등 서버 오류. 변경되지 않는다. code=COMMON_INTERNAL_ERROR */
            500: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/problem+json": components["schemas"]["ProblemDetail"];
                };
            };
            /** @description 로그인 세션 저장소 장애. code=AUTH_SESSION_STORE_UNAVAILABLE */
            503: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/problem+json": components["schemas"]["ProblemDetail"];
                };
            };
        };
    };
    listDonations: {
        parameters: {
            query?: {
                /**
                 * @description 앞 페이지의 nextCursor(선택). 없으면 최신부터이고 빈 값은 거부한다
                 * @example djE6MTc5ODE4NTYwMDEyMzQ1NjoxMDA
                 */
                cursor?: string;
                /**
                 * @description 페이지 크기(1~100, 기본 20)
                 * @example 20
                 */
                size?: number;
            };
            header?: never;
            path: {
                /**
                 * @description 방송 ID
                 * @example 10
                 */
                broadcastId: number;
            };
            cookie?: never;
        };
        requestBody?: never;
        responses: {
            /** @description 후원 목록 한 페이지. 후원이 없으면 빈 목록 */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "*/*": components["schemas"]["PublicDonationPageResponse"];
                };
            };
            /** @description cursor가 빈 값이거나 올바르지 않음, size가 범위 밖·빈 값·숫자가 아님, 방송 ID가 범위 밖. code=COMMON_INVALID_INPUT */
            400: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/problem+json": components["schemas"]["ProblemDetail"];
                };
            };
            /** @description 없는 방송 또는 삭제된 방송. code=BROADCAST_NOT_FOUND */
            404: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/problem+json": components["schemas"]["ProblemDetail"];
                };
            };
            /** @description 회원 조회 장애 등 서버 오류. code=COMMON_INTERNAL_ERROR */
            500: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/problem+json": components["schemas"]["ProblemDetail"];
                };
            };
        };
    };
    summarizeDonations: {
        parameters: {
            query?: never;
            header?: never;
            path: {
                /**
                 * @description 방송 ID
                 * @example 10
                 */
                broadcastId: number;
            };
            cookie?: never;
        };
        requestBody?: never;
        responses: {
            /** @description 후원 합계. 후원이 없으면 둘 다 0 */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "*/*": components["schemas"]["DonationSummaryResponse"];
                };
            };
            /** @description 방송 ID가 범위 밖. code=COMMON_INVALID_INPUT */
            400: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/problem+json": components["schemas"]["ProblemDetail"];
                };
            };
            /** @description 없는 방송 또는 삭제된 방송. code=BROADCAST_NOT_FOUND */
            404: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/problem+json": components["schemas"]["ProblemDetail"];
                };
            };
            /** @description 서버 오류. code=COMMON_INTERNAL_ERROR */
            500: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/problem+json": components["schemas"]["ProblemDetail"];
                };
            };
            /** @description 동시에 처리하는 합계 조회가 한도에 참. 잠시 뒤 다시 요청 가능. code=DONATION_SUMMARY_BUSY */
            503: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/problem+json": components["schemas"]["ProblemDetail"];
                };
            };
        };
    };
    getRecordingStatus: {
        parameters: {
            query?: never;
            header?: never;
            path: {
                /** @description 방송 ID */
                broadcastId: number;
            };
            cookie?: never;
        };
        requestBody?: never;
        responses: {
            /** @description 녹화 상태 */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["RecordingStatusResponse"];
                };
            };
            /** @description 범위를 넘는 방송 ID. code=COMMON_BAD_REQUEST */
            400: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/problem+json": components["schemas"]["ProblemDetail"];
                };
            };
            /** @description 인증 없음·세션 만료. code=AUTH_UNAUTHENTICATED */
            401: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/problem+json": components["schemas"]["ProblemDetail"];
                };
            };
            /** @description 방송자가 아님. code=AUTH_ACCESS_DENIED */
            403: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/problem+json": components["schemas"]["ProblemDetail"];
                };
            };
            /** @description 없거나 삭제된 방송(code=BROADCAST_NOT_FOUND), 녹화가 없는 방송(code=RECORDING_NOT_FOUND) */
            404: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/problem+json": components["schemas"]["ProblemDetail"];
                };
            };
            /** @description 서버 오류. code=COMMON_INTERNAL_ERROR */
            500: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/problem+json": components["schemas"]["ProblemDetail"];
                };
            };
            /** @description 로그인 세션 저장소 장애. code=AUTH_SESSION_STORE_UNAVAILABLE */
            503: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/problem+json": components["schemas"]["ProblemDetail"];
                };
            };
        };
    };
    listBroadcastRecordings: {
        parameters: {
            query?: {
                /** @description 페이지 번호(0부터, 기본 0) */
                page?: number;
                /** @description 페이지 크기(1~100, 기본 20) */
                size?: number;
            };
            header?: never;
            path: {
                /** @description 방송 ID */
                broadcastId: number;
            };
            cookie?: never;
        };
        requestBody?: never;
        responses: {
            /** @description 다시보기 한 페이지 */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["RecordingPageResponse"];
                };
            };
            /** @description page·size 범위 위반 또는 page×size 초과(code=COMMON_INVALID_INPUT), 숫자가 아니거나 범위를 넘는 page·size, 범위를 넘는 방송 ID(code=COMMON_BAD_REQUEST) */
            400: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/problem+json": components["schemas"]["ProblemDetail"];
                };
            };
            /** @description 없거나 삭제된 방송. code=BROADCAST_NOT_FOUND */
            404: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/problem+json": components["schemas"]["ProblemDetail"];
                };
            };
            /** @description 방송·회원 조회 장애 등 서버 오류. 빈 목록으로 바꾸지 않는다. code=COMMON_INTERNAL_ERROR */
            500: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/problem+json": components["schemas"]["ProblemDetail"];
                };
            };
        };
    };
    getDetail: {
        parameters: {
            query?: never;
            header?: never;
            path: {
                /**
                 * @description 방송 ID
                 * @example 10
                 */
                id: number;
            };
            cookie?: never;
        };
        requestBody?: never;
        responses: {
            /** @description 방송 상세 */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "*/*": components["schemas"]["BroadcastResponse"];
                };
            };
            /** @description 없는 방송 또는 삭제된 방송. code=BROADCAST_NOT_FOUND */
            404: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/problem+json": components["schemas"]["ProblemDetail"];
                };
            };
            /** @description 방송 소유자 회원을 찾을 수 없음(데이터 손상, BC-D027). code=COMMON_INTERNAL_ERROR */
            500: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/problem+json": components["schemas"]["ProblemDetail"];
                };
            };
        };
    };
    delete: {
        parameters: {
            query?: never;
            header?: never;
            path: {
                /** @description 방송 ID */
                id: number;
            };
            cookie?: never;
        };
        requestBody?: never;
        responses: {
            /** @description 삭제 성공 */
            204: {
                headers: {
                    [name: string]: unknown;
                };
                content?: never;
            };
            /** @description 인증 없음·세션 만료. code=AUTH_UNAUTHENTICATED */
            401: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/problem+json": components["schemas"]["ProblemDetail"];
                };
            };
            /** @description 타인 방송(AUTH_ACCESS_DENIED) 또는 CSRF 실패(AUTH_CSRF_INVALID) */
            403: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/problem+json": components["schemas"]["ProblemDetail"];
                };
            };
            /** @description 없는 방송 또는 삭제된 방송. code=BROADCAST_NOT_FOUND */
            404: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/problem+json": components["schemas"]["ProblemDetail"];
                };
            };
            /** @description 삭제 불가 상태(BROADCAST_DELETE_NOT_ALLOWED) 또는 경쟁 충돌(BROADCAST_CHANGE_CONFLICT) */
            409: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/problem+json": components["schemas"]["ProblemDetail"];
                };
            };
        };
    };
    update: {
        parameters: {
            query?: never;
            header?: never;
            path: {
                /** @description 방송 ID */
                id: number;
            };
            cookie?: never;
        };
        requestBody: {
            content: {
                "application/json": components["schemas"]["BroadcastUpdateRequest"];
            };
        };
        responses: {
            /** @description 수정 성공 또는 동일 값 */
            204: {
                headers: {
                    [name: string]: unknown;
                };
                content?: never;
            };
            /** @description 제목·설명 형식 오류(COMMON_INVALID_INPUT) 또는 본문·JSON 오류(COMMON_BAD_REQUEST) */
            400: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/problem+json": components["schemas"]["ProblemDetail"];
                };
            };
            /** @description 인증 없음·세션 만료. code=AUTH_UNAUTHENTICATED */
            401: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/problem+json": components["schemas"]["ProblemDetail"];
                };
            };
            /** @description 타인 방송(AUTH_ACCESS_DENIED) 또는 CSRF 실패(AUTH_CSRF_INVALID) */
            403: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/problem+json": components["schemas"]["ProblemDetail"];
                };
            };
            /** @description 없는 방송 또는 삭제된 방송. code=BROADCAST_NOT_FOUND */
            404: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/problem+json": components["schemas"]["ProblemDetail"];
                };
            };
            /** @description 수정·삭제 경쟁 충돌. code=BROADCAST_CHANGE_CONFLICT */
            409: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/problem+json": components["schemas"]["ProblemDetail"];
                };
            };
        };
    };
    reconnect: {
        parameters: {
            query?: never;
            header?: never;
            path: {
                /**
                 * @description 방송 ID
                 * @example 10
                 */
                id: number;
            };
            cookie?: never;
        };
        requestBody?: never;
        responses: {
            /** @description 재연결 준비 결과 */
            201: {
                headers: {
                    /** @description no-store */
                    "Cache-Control"?: string;
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["StreamStartResponse"];
                };
            };
            /** @description 방송 ID가 처리할 수 있는 숫자 범위를 넘음. code=COMMON_BAD_REQUEST */
            400: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/problem+json": components["schemas"]["ProblemDetail"];
                };
            };
            /** @description 인증 없음·세션 만료. code=AUTH_UNAUTHENTICATED */
            401: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/problem+json": components["schemas"]["ProblemDetail"];
                };
            };
            /** @description 타인 방송·활성 회원 아님(AUTH_ACCESS_DENIED) 또는 CSRF 실패(AUTH_CSRF_INVALID) */
            403: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/problem+json": components["schemas"]["ProblemDetail"];
                };
            };
            /** @description 없는 방송 또는 삭제된 방송. code=BROADCAST_NOT_FOUND */
            404: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/problem+json": components["schemas"]["ProblemDetail"];
                };
            };
            /** @description INTERRUPTED가 아닌 방송(STREAM_NOT_RECONNECTABLE), 재연결 마감 경과(STREAM_RECONNECT_EXPIRED), 송출 중이거나 연결 상태를 확인할 수 없는 세션 있음(STREAM_SESSION_IN_USE), 동시 요청 경쟁(STREAM_SESSION_CONFLICT, 다시 요청 가능) */
            409: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/problem+json": components["schemas"]["ProblemDetail"];
                };
            };
            /** @description 방송 서버에 연결할 수 없어 기존 송출의 상태를 확인하지 못함. 기존 송출 세션은 그대로이며 잠시 뒤 다시 요청 가능. code=MEDIA_SERVER_UNAVAILABLE */
            503: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/problem+json": components["schemas"]["ProblemDetail"];
                };
            };
        };
    };
    start: {
        parameters: {
            query?: never;
            header?: never;
            path: {
                /**
                 * @description 방송 ID
                 * @example 10
                 */
                id: number;
            };
            cookie?: never;
        };
        requestBody?: never;
        responses: {
            /** @description 송출 준비 결과 */
            201: {
                headers: {
                    /** @description no-store */
                    "Cache-Control"?: string;
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["StreamStartResponse"];
                };
            };
            /** @description 방송 ID가 처리할 수 있는 숫자 범위를 넘음. code=COMMON_BAD_REQUEST */
            400: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/problem+json": components["schemas"]["ProblemDetail"];
                };
            };
            /** @description 인증 없음·세션 만료. code=AUTH_UNAUTHENTICATED */
            401: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/problem+json": components["schemas"]["ProblemDetail"];
                };
            };
            /** @description 타인 방송·활성 회원 아님(AUTH_ACCESS_DENIED) 또는 CSRF 실패(AUTH_CSRF_INVALID) */
            403: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/problem+json": components["schemas"]["ProblemDetail"];
                };
            };
            /** @description 없는 방송 또는 삭제된 방송. code=BROADCAST_NOT_FOUND */
            404: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/problem+json": components["schemas"]["ProblemDetail"];
                };
            };
            /** @description READY가 아닌 방송(STREAM_NOT_STARTABLE), 송출 연결이 진행 중인 세션 있음(STREAM_SESSION_IN_USE, 연결이 끊긴 세션은 자격증명 만료 뒤 다시 요청 가능), 동시 요청 경쟁(STREAM_SESSION_CONFLICT, 다시 요청 가능) */
            409: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/problem+json": components["schemas"]["ProblemDetail"];
                };
            };
            /** @description 방송 서버에 연결할 수 없어 기존 송출의 상태를 확인하지 못함. 기존 송출 세션은 그대로이며 잠시 뒤 다시 요청 가능. code=MEDIA_SERVER_UNAVAILABLE */
            503: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/problem+json": components["schemas"]["ProblemDetail"];
                };
            };
        };
    };
    stop: {
        parameters: {
            query?: never;
            header?: never;
            path: {
                /**
                 * @description 방송 ID
                 * @example 10
                 */
                id: number;
            };
            cookie?: never;
        };
        requestBody?: never;
        responses: {
            /** @description 종료 결과 */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["StreamStopResponse"];
                };
            };
            /** @description 방송 ID가 처리할 수 있는 숫자 범위를 넘음. code=COMMON_BAD_REQUEST */
            400: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/problem+json": components["schemas"]["ProblemDetail"];
                };
            };
            /** @description 인증 없음·세션 만료. code=AUTH_UNAUTHENTICATED */
            401: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/problem+json": components["schemas"]["ProblemDetail"];
                };
            };
            /** @description 타인 방송(AUTH_ACCESS_DENIED) 또는 CSRF 실패(AUTH_CSRF_INVALID) */
            403: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/problem+json": components["schemas"]["ProblemDetail"];
                };
            };
            /** @description 없는 방송 또는 삭제된 방송. code=BROADCAST_NOT_FOUND */
            404: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/problem+json": components["schemas"]["ProblemDetail"];
                };
            };
            /** @description 아직 시작하지 않은 방송(STREAM_NOT_STOPPABLE), 동시 요청 경쟁(STREAM_SESSION_CONFLICT, 다시 요청 가능) */
            409: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/problem+json": components["schemas"]["ProblemDetail"];
                };
            };
        };
    };
    getPlayback: {
        parameters: {
            query?: never;
            header?: never;
            path: {
                /**
                 * @description 방송 ID
                 * @example 10
                 */
                id: number;
            };
            cookie?: never;
        };
        requestBody?: never;
        responses: {
            /** @description 재생 정보 */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["StreamPlaybackResponse"];
                };
            };
            /** @description 방송 ID가 처리할 수 있는 숫자 범위를 넘음. code=COMMON_BAD_REQUEST */
            400: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/problem+json": components["schemas"]["ProblemDetail"];
                };
            };
            /** @description 없는 방송 또는 삭제된 방송. code=BROADCAST_NOT_FOUND */
            404: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/problem+json": components["schemas"]["ProblemDetail"];
                };
            };
        };
    };
    getStreamStatus: {
        parameters: {
            query?: never;
            header?: never;
            path: {
                /**
                 * @description 방송 ID
                 * @example 10
                 */
                id: number;
            };
            cookie?: never;
        };
        requestBody?: never;
        responses: {
            /** @description 송출 상태 */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["StreamStatusResponse"];
                };
            };
            /** @description 방송 ID가 처리할 수 있는 숫자 범위를 넘음. code=COMMON_BAD_REQUEST */
            400: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/problem+json": components["schemas"]["ProblemDetail"];
                };
            };
            /** @description 없는 방송 또는 삭제된 방송. code=BROADCAST_NOT_FOUND */
            404: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/problem+json": components["schemas"]["ProblemDetail"];
                };
            };
        };
    };
    getViewerCount: {
        parameters: {
            query?: never;
            header?: never;
            path: {
                /**
                 * @description 방송 ID
                 * @example 10
                 */
                id: number;
            };
            cookie?: never;
        };
        requestBody?: never;
        responses: {
            /** @description 시청자 수 */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["ViewerCountResponse"];
                };
            };
            /** @description 방송 ID가 처리할 수 있는 숫자 범위를 넘음. code=COMMON_BAD_REQUEST */
            400: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/problem+json": components["schemas"]["ProblemDetail"];
                };
            };
            /** @description 없는 방송 또는 삭제된 방송. code=BROADCAST_NOT_FOUND */
            404: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/problem+json": components["schemas"]["ProblemDetail"];
                };
            };
        };
    };
    createOrder: {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        requestBody: {
            content: {
                "application/json": components["schemas"]["DonationOrderCreateRequest"];
            };
        };
        responses: {
            /** @description 같은 요청으로 이미 만든 주문 */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["DonationOrderResponse"];
                };
            };
            /** @description 새로 만든 주문 */
            201: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["DonationOrderResponse"];
                };
            };
            /** @description 필수 값 없음·금액 범위 위반·메시지 규칙 위반(code=COMMON_INVALID_INPUT, errors[]) 또는 본문 없음·JSON 오류·정수가 아닌 ID나 금액·UUID가 아닌 clientRequestId(code=COMMON_BAD_REQUEST) */
            400: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/problem+json": components["schemas"]["ProblemDetail"];
                };
            };
            /** @description 인증 없음·세션 만료 또는 회원을 찾을 수 없음. code=AUTH_UNAUTHENTICATED */
            401: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/problem+json": components["schemas"]["ProblemDetail"];
                };
            };
            /** @description 활성 회원이 아님(AUTH_ACCESS_DENIED) 또는 CSRF 실패(AUTH_CSRF_INVALID) */
            403: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/problem+json": components["schemas"]["ProblemDetail"];
                };
            };
            /** @description 없는 방송 또는 삭제된 방송. code=BROADCAST_NOT_FOUND */
            404: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/problem+json": components["schemas"]["ProblemDetail"];
                };
            };
            /** @description expectedMemberId가 로그인한 회원과 다름(MEMBER_EXPECTED_MEMBER_MISMATCH), 같은 clientRequestId로 다른 내용(DONATION_REQUEST_ID_CONFLICT), 방송 중이 아님(DONATION_BROADCAST_NOT_LIVE), 본인 방송(DONATION_SELF_NOT_ALLOWED), 수신자가 후원을 받을 수 없음(DONATION_RECIPIENT_UNAVAILABLE) */
            409: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/problem+json": components["schemas"]["ProblemDetail"];
                };
            };
            /** @description 생성 요청이 너무 많음. code=COMMON_TOO_MANY_REQUESTS */
            429: {
                headers: {
                    /** @description 다시 시도할 수 있을 때까지 초 */
                    "Retry-After"?: unknown;
                    [name: string]: unknown;
                };
                content: {
                    "application/problem+json": components["schemas"]["ProblemDetail"];
                };
            };
            /** @description 저장 장애 등 서버 오류. 저장 여부를 모르면 같은 clientRequestId로 다시 보낸다. code=COMMON_INTERNAL_ERROR */
            500: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/problem+json": components["schemas"]["ProblemDetail"];
                };
            };
            /** @description 요청 제한 저장소 장애(COMMON_RATE_LIMIT_UNAVAILABLE) 또는 로그인 세션 저장소 장애(AUTH_SESSION_STORE_UNAVAILABLE) */
            503: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/problem+json": components["schemas"]["ProblemDetail"];
                };
            };
        };
    };
    getOrder: {
        parameters: {
            query?: never;
            header?: never;
            path: {
                /** @description 주문 ID */
                orderId: string;
            };
            cookie?: never;
        };
        requestBody?: never;
        responses: {
            /** @description 후원 주문 */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["DonationOrderResponse"];
                };
            };
            /** @description 인증 없음·세션 만료. code=AUTH_UNAUTHENTICATED */
            401: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/problem+json": components["schemas"]["ProblemDetail"];
                };
            };
            /** @description 없는 주문·다른 회원의 주문·형식이 틀린 주문 ID. code=DONATION_ORDER_NOT_FOUND */
            404: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/problem+json": components["schemas"]["ProblemDetail"];
                };
            };
            /** @description 서버 오류. code=COMMON_INTERNAL_ERROR */
            500: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/problem+json": components["schemas"]["ProblemDetail"];
                };
            };
            /** @description 로그인 세션 저장소 장애. code=AUTH_SESSION_STORE_UNAVAILABLE */
            503: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/problem+json": components["schemas"]["ProblemDetail"];
                };
            };
        };
    };
    cancelOrder: {
        parameters: {
            query?: never;
            header?: never;
            path: {
                /** @description 주문 ID */
                orderId: string;
            };
            cookie?: never;
        };
        requestBody?: never;
        responses: {
            /** @description 취소된 주문(이미 취소한 주문 포함) */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["DonationOrderResponse"];
                };
            };
            /** @description 인증 없음·세션 만료. code=AUTH_UNAUTHENTICATED */
            401: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/problem+json": components["schemas"]["ProblemDetail"];
                };
            };
            /** @description CSRF 실패. code=AUTH_CSRF_INVALID */
            403: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/problem+json": components["schemas"]["ProblemDetail"];
                };
            };
            /** @description 없는 주문·다른 회원의 주문·형식이 틀린 주문 ID. code=DONATION_ORDER_NOT_FOUND */
            404: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/problem+json": components["schemas"]["ProblemDetail"];
                };
            };
            /** @description 만료됐거나 결제가 진행·종결된 주문. code=DONATION_ORDER_NOT_CANCELABLE */
            409: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/problem+json": components["schemas"]["ProblemDetail"];
                };
            };
            /** @description 서버 오류. code=COMMON_INTERNAL_ERROR */
            500: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/problem+json": components["schemas"]["ProblemDetail"];
                };
            };
            /** @description 로그인 세션 저장소 장애. code=AUTH_SESSION_STORE_UNAVAILABLE */
            503: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/problem+json": components["schemas"]["ProblemDetail"];
                };
            };
        };
    };
    confirmOrder: {
        parameters: {
            query?: never;
            header?: never;
            path: {
                /** @description 주문 ID */
                orderId: string;
            };
            cookie?: never;
        };
        requestBody: {
            content: {
                "application/json": components["schemas"]["DonationConfirmRequest"];
            };
        };
        responses: {
            /** @description 후원 확정(COMPLETED). 이미 확정된 주문의 재요청 포함 */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["DonationOrderResponse"];
                };
            };
            /** @description 결제 결과를 아직 확정하지 못했다(APPROVING·UNKNOWN). 이미 결제됐을 수 있으므로 새 주문을 만들거나 승인을 다시 요청하지 말고 기존 주문 조회로 결과를 확인한다. APPROVING은 마지막으로 확인된 상태이며, 결과 저장에 실패한 경우 실제 상태와 다를 수 있다 */
            202: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["DonationOrderResponse"];
                };
            };
            /** @description paymentKey나 amount가 없음·paymentKey 형식 위반(code=COMMON_INVALID_INPUT, errors[]) 또는 본문 없음·JSON 오류·정수가 아닌 amount(code=COMMON_BAD_REQUEST) */
            400: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/problem+json": components["schemas"]["ProblemDetail"];
                };
            };
            /** @description 인증 없음·세션 만료. code=AUTH_UNAUTHENTICATED */
            401: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/problem+json": components["schemas"]["ProblemDetail"];
                };
            };
            /** @description CSRF 실패. code=AUTH_CSRF_INVALID */
            403: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/problem+json": components["schemas"]["ProblemDetail"];
                };
            };
            /** @description 없는 주문·다른 회원의 주문·형식이 틀린 주문 ID. code=DONATION_ORDER_NOT_FOUND */
            404: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/problem+json": components["schemas"]["ProblemDetail"];
                };
            };
            /** @description 주문과 다른 금액(DONATION_AMOUNT_MISMATCH), 주문에 저장된 것과 다른 paymentKey(DONATION_PAYMENT_KEY_MISMATCH), 결제 거절(DONATION_PAYMENT_REJECTED), 취소·만료·환불된 주문(DONATION_ORDER_NOT_CONFIRMABLE), 다른 주문에 이미 쓴 paymentKey(DONATION_PAYMENT_KEY_MISMATCH). 적은 순서대로 판정한다 */
            409: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/problem+json": components["schemas"]["ProblemDetail"];
                };
            };
            /** @description 결제를 요청하기 전의 저장 장애 등 서버 오류. code=COMMON_INTERNAL_ERROR */
            500: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/problem+json": components["schemas"]["ProblemDetail"];
                };
            };
            /** @description 로그인 세션 저장소 장애. code=AUTH_SESSION_STORE_UNAVAILABLE */
            503: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/problem+json": components["schemas"]["ProblemDetail"];
                };
            };
        };
    };
    getMyProfile: {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        requestBody?: never;
        responses: {
            /** @description 내 정보 */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "*/*": components["schemas"]["MemberProfileResponse"];
                };
            };
            /** @description 인증 없음·세션 만료·회원 없음. code=AUTH_UNAUTHENTICATED */
            401: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/problem+json": components["schemas"]["ProblemDetail"];
                };
            };
            /** @description 사용이 중지된 계정. code=MEMBER_ACCOUNT_DISABLED */
            403: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/problem+json": components["schemas"]["ProblemDetail"];
                };
            };
            /** @description 인증 저장소 장애. code=AUTH_SESSION_STORE_UNAVAILABLE */
            503: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/problem+json": components["schemas"]["ProblemDetail"];
                };
            };
        };
    };
    changeNickname: {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        requestBody: {
            content: {
                "application/json": components["schemas"]["NicknameUpdateRequest"];
            };
        };
        responses: {
            /** @description 수정한 내 정보 */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "*/*": components["schemas"]["MemberProfileResponse"];
                };
            };
            /** @description 닉네임·expectedMemberId 형식 오류(필드 없음 포함, code=COMMON_INVALID_INPUT, errors[]) 또는 JSON 오류·expectedMemberId가 정수 리터럴이 아님(code=COMMON_BAD_REQUEST) */
            400: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/problem+json": components["schemas"]["ProblemDetail"];
                };
            };
            /** @description 인증 없음·세션 만료·회원 없음. code=AUTH_UNAUTHENTICATED */
            401: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/problem+json": components["schemas"]["ProblemDetail"];
                };
            };
            /** @description CSRF 실패(code=AUTH_CSRF_INVALID) 또는 사용이 중지된 계정(code=MEMBER_ACCOUNT_DISABLED) */
            403: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/problem+json": components["schemas"]["ProblemDetail"];
                };
            };
            /** @description 화면이 확인한 회원과 로그인한 회원이 다름. code=MEMBER_EXPECTED_MEMBER_MISMATCH(MB-D055). 변경하지 않고 쿠키 유지 */
            409: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/problem+json": components["schemas"]["ProblemDetail"];
                };
            };
            /** @description 인증 저장소 장애. code=AUTH_SESSION_STORE_UNAVAILABLE */
            503: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/problem+json": components["schemas"]["ProblemDetail"];
                };
            };
        };
    };
    changePassword: {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        requestBody: {
            content: {
                "application/json": components["schemas"]["PasswordChangeRequest"];
            };
        };
        responses: {
            /** @description 변경됨 */
            204: {
                headers: {
                    [name: string]: unknown;
                };
                content?: never;
            };
            /** @description 현재 비밀번호 불일치(code=MEMBER_CURRENT_PASSWORD_MISMATCH), 새 비밀번호 정책 위반(code=COMMON_INVALID_INPUT, errors[] field=newPassword), 유출 비밀번호(code=MEMBER_PASSWORD_BREACHED), 비밀번호가 없는 계정(code=MEMBER_PASSWORD_CHANGE_NOT_ALLOWED) */
            400: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/problem+json": components["schemas"]["ProblemDetail"];
                };
            };
            /** @description 인증 없음·세션 만료·회원 없음. code=AUTH_UNAUTHENTICATED */
            401: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/problem+json": components["schemas"]["ProblemDetail"];
                };
            };
            /** @description CSRF 실패(code=AUTH_CSRF_INVALID) 또는 사용이 중지된 계정(code=MEMBER_ACCOUNT_DISABLED) */
            403: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/problem+json": components["schemas"]["ProblemDetail"];
                };
            };
            /** @description 동시에 다른 변경이 먼저 반영됨. code=MEMBER_PASSWORD_CHANGE_CONFLICT */
            409: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/problem+json": components["schemas"]["ProblemDetail"];
                };
            };
            /** @description 현재 비밀번호 실패가 많음(Retry-After). code=MEMBER_PASSWORD_CHANGE_TEMPORARILY_BLOCKED */
            429: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/problem+json": components["schemas"]["ProblemDetail"];
                };
            };
            /** @description 인증 저장소 장애(code=AUTH_SESSION_STORE_UNAVAILABLE) 또는 유출 비밀번호 확인 불가(code=MEMBER_PASSWORD_CHECK_UNAVAILABLE) */
            503: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/problem+json": components["schemas"]["ProblemDetail"];
                };
            };
        };
    };
    logoutAll: {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        requestBody: {
            content: {
                "application/json": components["schemas"]["ExpectedMemberRequest"];
            };
        };
        responses: {
            /** @description 모든 기기에서 로그아웃됨(쿠키 삭제, 새 XSRF-TOKEN) */
            204: {
                headers: {
                    [name: string]: unknown;
                };
                content?: never;
            };
            /** @description expectedMemberId 누락·범위 밖(code=COMMON_INVALID_INPUT) 또는 본문 없음·JSON·타입 오류(code=COMMON_BAD_REQUEST) */
            400: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/problem+json": components["schemas"]["ProblemDetail"];
                };
            };
            /** @description 인증 없음·세션 만료. code=AUTH_UNAUTHENTICATED */
            401: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/problem+json": components["schemas"]["ProblemDetail"];
                };
            };
            /** @description CSRF 실패. code=AUTH_CSRF_INVALID */
            403: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/problem+json": components["schemas"]["ProblemDetail"];
                };
            };
            /** @description 확인한 회원과 로그인한 회원이 다름(아무것도 바뀌지 않음, 쿠키·CSRF 토큰 유지). code=MEMBER_EXPECTED_MEMBER_MISMATCH */
            409: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/problem+json": components["schemas"]["ProblemDetail"];
                };
            };
            /** @description 인증 저장소 장애(쿠키·CSRF 토큰 유지, 다시 시도 가능). code=AUTH_SESSION_STORE_UNAVAILABLE */
            503: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/problem+json": components["schemas"]["ProblemDetail"];
                };
            };
        };
    };
    withdraw: {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        requestBody: {
            content: {
                "application/json": components["schemas"]["WithdrawalRequest"];
            };
        };
        responses: {
            /** @description 탈퇴됨(쿠키 삭제, 새 XSRF-TOKEN) */
            204: {
                headers: {
                    [name: string]: unknown;
                };
                content?: never;
            };
            /** @description expectedMemberId 누락·범위 밖(code=COMMON_INVALID_INPUT) 또는 본문 없음·JSON·타입 오류(code=COMMON_BAD_REQUEST), 입력 오류(둘 다·둘 다 없음·형식, code=COMMON_INVALID_INPUT), 현재 비밀번호 불일치(code=MEMBER_CURRENT_PASSWORD_MISMATCH), 계정 유형과 다른 확인 방식(code=MEMBER_WITHDRAWAL_METHOD_MISMATCH), 인증 번호 불일치(code=MEMBER_WITHDRAWAL_OTP_MISMATCH), 인증 번호 없음·만료·횟수 소진·다른 세션(code=MEMBER_WITHDRAWAL_OTP_INVALID) */
            400: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/problem+json": components["schemas"]["ProblemDetail"];
                };
            };
            /** @description 인증 없음·세션 만료·회원 없음. code=AUTH_UNAUTHENTICATED */
            401: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/problem+json": components["schemas"]["ProblemDetail"];
                };
            };
            /** @description CSRF 실패(code=AUTH_CSRF_INVALID) 또는 사용이 중지된 계정(code=MEMBER_ACCOUNT_DISABLED) */
            403: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/problem+json": components["schemas"]["ProblemDetail"];
                };
            };
            /** @description 확인한 회원과 로그인한 회원이 다름(아무것도 바뀌지 않음, 쿠키·CSRF 토큰 유지). code=MEMBER_EXPECTED_MEMBER_MISMATCH, 마지막 관리자(code=MEMBER_LAST_ADMIN_PROTECTED), 다른 변경과 겹침(code=MEMBER_ADMIN_CHANGE_CONFLICT), 확인한 비밀번호가 그 사이 바뀜(code=MEMBER_PASSWORD_CHANGE_CONFLICT) */
            409: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/problem+json": components["schemas"]["ProblemDetail"];
                };
            };
            /** @description 비밀번호 실패가 많음(code=MEMBER_PASSWORD_CHANGE_TEMPORARILY_BLOCKED) 또는 인증 번호 확인 실패 한도(code=AUTH_OTP_RATE_LIMITED). Retry-After */
            429: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/problem+json": components["schemas"]["ProblemDetail"];
                };
            };
            /** @description 인증 저장소 장애(탈퇴되지 않음, 쿠키·CSRF 토큰 유지). code=AUTH_SESSION_STORE_UNAVAILABLE */
            503: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/problem+json": components["schemas"]["ProblemDetail"];
                };
            };
        };
    };
    issueWithdrawalOtp: {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        requestBody: {
            content: {
                "application/json": components["schemas"]["ExpectedMemberRequest"];
            };
        };
        responses: {
            /** @description 인증 번호 발송됨(만료 시각) */
            202: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "*/*": components["schemas"]["WithdrawalOtpResponse"];
                };
            };
            /** @description 비밀번호로 가입한 회원(code=MEMBER_WITHDRAWAL_METHOD_MISMATCH) 또는 expectedMemberId 누락·범위 밖(code=COMMON_INVALID_INPUT) 또는 본문 없음·JSON·타입 오류(code=COMMON_BAD_REQUEST) */
            400: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/problem+json": components["schemas"]["ProblemDetail"];
                };
            };
            /** @description 인증 없음·세션 만료·회원 없음. code=AUTH_UNAUTHENTICATED */
            401: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/problem+json": components["schemas"]["ProblemDetail"];
                };
            };
            /** @description CSRF 실패(code=AUTH_CSRF_INVALID) 또는 사용이 중지된 계정(code=MEMBER_ACCOUNT_DISABLED) */
            403: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/problem+json": components["schemas"]["ProblemDetail"];
                };
            };
            /** @description 확인한 회원과 로그인한 회원이 다름(아무것도 바뀌지 않음, 쿠키·CSRF 토큰 유지). code=MEMBER_EXPECTED_MEMBER_MISMATCH */
            409: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/problem+json": components["schemas"]["ProblemDetail"];
                };
            };
            /** @description 인증 번호 발급 간격·횟수 또는 확인 실패 한도 초과(Retry-After). code=AUTH_OTP_RATE_LIMITED */
            429: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/problem+json": components["schemas"]["ProblemDetail"];
                };
            };
            /** @description 메일 발송 실패(code=MEMBER_OTP_DELIVERY_UNAVAILABLE) 또는 인증 저장소 장애(code=AUTH_SESSION_STORE_UNAVAILABLE) */
            503: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/problem+json": components["schemas"]["ProblemDetail"];
                };
            };
        };
    };
    listRecordings: {
        parameters: {
            query?: {
                /** @description 페이지 번호(0부터, 기본 0) */
                page?: number;
                /** @description 페이지 크기(1~100, 기본 20) */
                size?: number;
            };
            header?: never;
            path?: never;
            cookie?: never;
        };
        requestBody?: never;
        responses: {
            /** @description 다시보기 한 페이지 */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["RecordingPageResponse"];
                };
            };
            /** @description page·size 범위 위반 또는 page×size 초과(code=COMMON_INVALID_INPUT), 숫자가 아니거나 범위를 넘는 page·size(code=COMMON_BAD_REQUEST) */
            400: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/problem+json": components["schemas"]["ProblemDetail"];
                };
            };
            /** @description 방송·회원 조회 장애 등 서버 오류. 빈 목록으로 바꾸지 않는다. code=COMMON_INTERNAL_ERROR */
            500: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/problem+json": components["schemas"]["ProblemDetail"];
                };
            };
        };
    };
    getRecording: {
        parameters: {
            query?: never;
            header?: never;
            path: {
                /** @description 녹화 ID */
                recordingId: number;
            };
            cookie?: never;
        };
        requestBody?: never;
        responses: {
            /** @description 다시보기 상세 */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["RecordingDetailResponse"];
                };
            };
            /** @description 범위를 넘는 녹화 ID. code=COMMON_BAD_REQUEST */
            400: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/problem+json": components["schemas"]["ProblemDetail"];
                };
            };
            /** @description 없는 녹화, 공개 전·공개 보류·만료, 삭제된 방송, 탈퇴한 방송자. 이유는 구분하지 않는다. code=RECORDING_NOT_FOUND */
            404: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/problem+json": components["schemas"]["ProblemDetail"];
                };
            };
            /** @description 방송·회원 조회 장애 등 서버 오류. code=COMMON_INTERNAL_ERROR */
            500: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/problem+json": components["schemas"]["ProblemDetail"];
                };
            };
        };
    };
    deleteRecording: {
        parameters: {
            query?: never;
            header?: never;
            path: {
                /** @description 녹화 ID */
                recordingId: number;
            };
            cookie?: never;
        };
        requestBody?: never;
        responses: {
            /** @description 삭제함 */
            204: {
                headers: {
                    [name: string]: unknown;
                };
                content?: never;
            };
            /** @description 범위를 넘는 녹화 ID. code=COMMON_BAD_REQUEST */
            400: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/problem+json": components["schemas"]["ProblemDetail"];
                };
            };
            /** @description 인증 없음·세션 만료. code=AUTH_UNAUTHENTICATED */
            401: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/problem+json": components["schemas"]["ProblemDetail"];
                };
            };
            /** @description 공개 중인 다른 회원의 다시보기(code=AUTH_ACCESS_DENIED), CSRF 토큰 없음·불일치(code=AUTH_CSRF_INVALID) */
            403: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/problem+json": components["schemas"]["ProblemDetail"];
                };
            };
            /** @description 없거나 이미 지운 녹화, 삭제된 방송, 볼 수 없는 다른 회원의 녹화. 이유는 구분하지 않는다. code=RECORDING_NOT_FOUND */
            404: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/problem+json": components["schemas"]["ProblemDetail"];
                };
            };
            /** @description 방송이 끝나지 않음. code=RECORDING_DELETE_NOT_ALLOWED */
            409: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/problem+json": components["schemas"]["ProblemDetail"];
                };
            };
            /** @description 서버 오류. code=COMMON_INTERNAL_ERROR */
            500: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/problem+json": components["schemas"]["ProblemDetail"];
                };
            };
            /** @description 로그인 세션 저장소 장애. code=AUTH_SESSION_STORE_UNAVAILABLE */
            503: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/problem+json": components["schemas"]["ProblemDetail"];
                };
            };
        };
    };
    issuePlaybackUrl: {
        parameters: {
            query?: never;
            header?: never;
            path: {
                /** @description 녹화 ID */
                recordingId: number;
            };
            cookie?: never;
        };
        requestBody?: never;
        responses: {
            /** @description 재생 URL */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["RecordingPlaybackResponse"];
                };
            };
            /** @description 범위를 넘는 녹화 ID. code=COMMON_BAD_REQUEST */
            400: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/problem+json": components["schemas"]["ProblemDetail"];
                };
            };
            /** @description 없는 녹화, 공개 전·공개 보류·만료, 삭제된 방송, 탈퇴한 방송자. 이유는 구분하지 않는다(code=RECORDING_NOT_FOUND). 영상 파일이 Storage에 없음(code=RECORDING_FILE_NOT_FOUND) */
            404: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/problem+json": components["schemas"]["ProblemDetail"];
                };
            };
            /** @description 방송·회원 조회 장애 등 서버 오류. code=COMMON_INTERNAL_ERROR */
            500: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/problem+json": components["schemas"]["ProblemDetail"];
                };
            };
            /** @description 파일이 있는지 확인하지 못했거나 재생할 수 있는 URL을 만들지 못함(code=RECORDING_STORAGE_UNAVAILABLE) 또는 동시에 확인하는 요청이 한도에 참(code=RECORDING_PLAYBACK_BUSY). 잠시 뒤 다시 요청할 수 있다 */
            503: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/problem+json": components["schemas"]["ProblemDetail"];
                };
            };
        };
    };
}
