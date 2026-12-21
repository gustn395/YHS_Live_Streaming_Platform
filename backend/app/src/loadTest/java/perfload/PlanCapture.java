package perfload;

import java.util.Set;
import java.util.concurrent.Callable;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.regex.Pattern;

/**
 * 실행 계획 수집 구간의 경계(RF-04 ④ 설계 DQ3 보완, R2 Q1). 계획 로그(auto_explain)는 custom plan의 바인딩 값을 상수로 담으므로,
 * 수집 중에는 로그인 없는 합성 데이터 조회만 돌게 막는다: 허용 묶음({@link #SUITES})과 DB 백그라운드 작업을 모두 끈 기준
 * 시나리오에서만 켜고, 그동안 보내는 HTTP 요청은 공개 방송 조회 GET뿐이다. 원시 로그는 파일·예외 메시지·보고서에 옮기지 않는다.
 */
final class PlanCapture {

    static final Set<String> SUITES = Set.of("list", "cleanup", "f52", "trgm");
    /** {@link PerfServerMain#SCHEDULERS_OFF}만 쓰는 시나리오. DB에 닿는 주기 작업이 모두 꺼져 있다. */
    static final String SCENARIO = "baseline";
    private static final String PUBLIC_PREFIX = "/api/v1/broadcasts";
    /** 펼친 반복: 따옴표 짝('') 사이를 한 번에 먹어 긴 상수에서도 스택이 넘치지 않는다. */
    private static final Pattern STRING_LITERAL = Pattern.compile("'[^']*+(?:''[^']*+)*+'");
    private static final Pattern NUMBER_LITERAL = Pattern.compile("(?<![\\w$.])\\d+(?:\\.\\d+)?(?![\\w.])");

    private PlanCapture() {
    }

    /** 계획 로깅을 켜고 끄는 동작. */
    interface Toggle {
        void set(boolean enabled) throws Exception;
    }

    static void requireAllowed(String suite, String scenario) {
        if (!SUITES.contains(suite) || !SCENARIO.equals(scenario)) {
            throw new IllegalStateException("계획 수집은 " + SUITES + " 묶음의 " + SCENARIO + " 시나리오에서만 한다: " + suite
                    + "/" + scenario);
        }
    }

    static void requireRequestAllowed(boolean capturing, String method, String path) {
        if (capturing && !("GET".equals(method) && path.startsWith(PUBLIC_PREFIX))) {
            throw new IllegalStateException("계획 수집 중에는 공개 방송 조회 GET만 보낸다: " + method + " " + path);
        }
    }

    /** 수집 표시를 올리고 로깅을 켠 채 본문을 실행한다. 정상·예외 모두 로깅을 끄고 표시를 내린다. 끄기 실패는 본문 예외에 덧붙인다. */
    static <T> T run(Toggle toggle, AtomicBoolean active, Callable<T> body) throws Exception {
        Exception failure = null;
        try {
            active.set(true);
            toggle.set(true);
            return body.call();
        } catch (Exception ex) {
            failure = ex;
            throw ex;
        } finally {
            try {
                toggle.set(false);
            } catch (Exception off) {
                if (failure == null) {
                    throw off;
                }
                failure.addSuppressed(off);
            } finally {
                active.set(false);
            }
        }
    }

    /** 보고서에 옮기는 문장에서 문자열·숫자 상수를 {@code ?}로 바꾼다. 바인딩 자리({@code $n})와 별칭({@code b1_0})은 둔다. */
    static String redact(String queryText) {
        return NUMBER_LITERAL.matcher(STRING_LITERAL.matcher(queryText).replaceAll("?")).replaceAll("?");
    }
}
