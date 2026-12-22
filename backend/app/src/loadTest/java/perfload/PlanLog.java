package perfload;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * PostgreSQL auto_explain(JSON 형식) 로그에서 실행 계획 요약을 뽑는다(RF-D022 (3), ④ 설계 DQ3). 쓰는 값은 실행 시간·버퍼·스캔 행 수·
 * 노드 종류와 SQL 문장(자리표시자 그대로)뿐이다. 바인딩 값("Query Parameters")은 읽지 않으므로 결과에 남지 않는다. 원문 로그는
 * 측정 컨테이너와 함께 사라지고 보고서에는 이 요약만 적는다.
 */
final class PlanLog {

    private static final Pattern HEADER = Pattern.compile("duration: ([0-9.]+) ms\\s+plan:");
    /** 글자마다 되풀이하는 {@code (?:a|b)*}는 긴 문장에서 스택이 넘친다. 이스케이프 사이를 한 번에 먹는 펼친 반복을 쓴다. */
    private static final Pattern QUERY_TEXT = Pattern.compile("\"Query Text\": \"([^\"\\\\]*+(?:\\\\.[^\"\\\\]*+)*+)\"");
    private static final Pattern NODE = Pattern.compile("\"Node Type\": \"([^\"]+)\"");
    private static final Pattern INDEX = Pattern.compile("\"Index Name\": \"([^\"]+)\"");
    private static final Pattern REMOVED = Pattern.compile("\"Rows Removed by Filter\": (\\d+)");

    private PlanLog() {
    }

    record Plan(double durationMs, String queryText, double totalTimeMs, long sharedHit, long sharedRead,
                long rowsRemovedByFilter, List<String> nodes) {

        boolean countQuery() {
            return queryText.stripLeading().toLowerCase().startsWith("select count(");
        }
    }

    static List<Plan> parse(String log) {
        List<Plan> plans = new ArrayList<>();
        String[] lines = log.split("\\R");
        for (int i = 0; i < lines.length; i++) {
            Matcher header = HEADER.matcher(lines[i]);
            if (!header.find()) {
                continue;
            }
            StringBuilder json = new StringBuilder();
            int depth = 0;
            int j = i + 1;
            for (; j < lines.length; j++) {
                String line = lines[j];
                json.append(line).append('\n');
                depth += count(line, '{') - count(line, '}');
                if (depth <= 0 && line.contains("}")) {
                    break;
                }
            }
            plans.add(plan(Double.parseDouble(header.group(1)), json.toString()));
            i = j;
        }
        return plans;
    }

    private static Plan plan(double durationMs, String json) {
        Matcher query = QUERY_TEXT.matcher(json);
        String text = query.find() ? query.group(1).replace("\\\"", "\"").replace("\\\\", "\\")
                .replaceAll("\\\\[nt]", " ").replaceAll("\\s+", " ").trim() : "";
        // 루트 노드의 값이 JSON에서 먼저 나온다(하위 노드는 "Plans" 배열 안)
        double total = first(json, "Actual Total Time");
        long hit = (long) first(json, "Shared Hit Blocks");
        long read = (long) first(json, "Shared Read Blocks");
        long removed = 0;
        Matcher filter = REMOVED.matcher(json);
        while (filter.find()) {
            removed += Long.parseLong(filter.group(1));
        }
        List<String> nodes = new ArrayList<>();
        Matcher node = NODE.matcher(json);
        while (node.find()) {
            int next = json.indexOf("\"Node Type\"", node.end());
            String scope = json.substring(node.end(), next < 0 ? json.length() : next);
            Matcher index = INDEX.matcher(scope);
            nodes.add(index.find() ? node.group(1) + "(" + index.group(1) + ")" : node.group(1));
        }
        return new Plan(durationMs, text, total, hit, read, removed, List.copyOf(nodes));
    }

    private static double first(String json, String key) {
        Matcher matcher = Pattern.compile("\"" + key + "\": ([0-9.]+)").matcher(json);
        return matcher.find() ? Double.parseDouble(matcher.group(1)) : 0;
    }

    private static int count(String line, char c) {
        int n = 0;
        boolean inString = false;
        for (int i = 0; i < line.length(); i++) {
            char ch = line.charAt(i);
            if (ch == '\\') {
                i++;
            } else if (ch == '"') {
                inString = !inString;
            } else if (!inString && ch == c) {
                n++;
            }
        }
        return n;
    }
}
