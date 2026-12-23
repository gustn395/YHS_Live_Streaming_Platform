package chatload;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.stream.Collectors;

/** 같은 발신자·clientMessageId로 두 번 보낸 결과의 정합성(CH-D007·CH-D023). 어긋난 항목을 저장·전달·요청 결과·오류로 나눠 돌려준다. */
final class DuplicateJudge {

    /** 저장 행 수, 구독자마다 받은 건수, 요청마다 서버가 낸 결과, 개인 오류 수. */
    record Observed(int rows, List<Integer> deliveries, List<String> results, int errors) {
    }

    private DuplicateJudge() {
    }

    static List<String> problems(Observed observed) {
        List<String> problems = new ArrayList<>();
        if (observed.rows() != 1) {
            problems.add("저장 " + observed.rows() + "건");
        }
        if (observed.deliveries().stream().anyMatch(count -> count != 1)) {
            Map<Integer, Long> connections = observed.deliveries().stream()
                    .collect(Collectors.groupingBy(count -> count, TreeMap::new, Collectors.counting()));
            problems.add("전달(받은 횟수=연결 수) " + connections);
        }
        if (!observed.results().stream().sorted().toList().equals(List.of("DUPLICATE", "SENT"))) {
            problems.add("요청 결과 " + observed.results());
        }
        if (observed.errors() > 0) {
            problems.add("오류 " + observed.errors() + "건");
        }
        return problems;
    }
}
