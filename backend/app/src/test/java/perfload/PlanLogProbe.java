package perfload;

/** 다른 패키지 테스트가 계획 로그 수를 세도록 여는 테스트 전용 보조. */
public final class PlanLogProbe {

    private PlanLogProbe() {
    }

    public static int count(String log) {
        return PlanLog.parse(log).size();
    }

    /** 보고서로 옮기는 파싱 결과(문장·노드)에 {@code value}가 있는지. */
    public static boolean parsedContains(String log, String value) {
        return PlanLog.parse(log).stream().anyMatch(plan -> plan.queryText().contains(value)
                || plan.nodes().stream().anyMatch(node -> node.contains(value)));
    }
}
