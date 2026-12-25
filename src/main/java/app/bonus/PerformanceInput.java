package app.bonus;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static app.bonus.BonusProblem.*;
import static app.bonus.Performance.*;
import static java.math.BigDecimal.ZERO;

/** 网页和 Excel 共用同一份取值范围、精度和归一化规则。 */
final class PerformanceInput {
    private PerformanceInput() {}

    private static BigDecimal decimal(BigDecimal value, String name, int places, long limit) {
        check(value != null && value.signum() >= 0 && value.compareTo(BigDecimal.valueOf(limit)) <= 0,
                name + "须在 0 至 " + limit + " 之间");
        BigDecimal simple = value.stripTrailingZeros();
        check(simple.scale() <= places, name + "最多保留 " + places + " 位小数");
        return simple.scale() < 0 ? simple.setScale(0) : simple;
    }

    private static BigDecimal positive(BigDecimal value, String name) {
        BigDecimal number = decimal(value, name, 2, 999999999999L);
        check(number.signum() > 0, name + "必须大于零");
        return number;
    }

    static String text(String value, String name, int max) {
        check(value != null && !value.isBlank() && value.strip().length() <= max, name + "必填且不超过 " + max + " 字符");
        String result = value.strip();
        check(result.chars().noneMatch(Character::isISOControl), name + "含无效字符");
        return result;
    }

    static BigDecimal branchScore(BigDecimal score) {
        return decimal(score, "分公司上报分", 2, 30);
    }

    static Goal goal(Goal goal) {
        check(goal != null && goal.targets() != null, "请填写各项考核目标");
        String town = text(goal.town(), "乡镇", 80);
        String manager = text(goal.manager(), "负责人", 80);
        var targets = new LinkedHashMap<String, BigDecimal>();
        for (String metric : METRICS) {
            targets.put(metric, positive(goal.targets().get(metric), town + " · " + metric + "目标"));
        }
        check(goal.targets().size() == targets.size(), "目标表包含未知指标");
        BigDecimal score = goal.branchScore() == null ? null : branchScore(goal.branchScore());
        return new Goal(text(goal.unit(), "单位编码", 20), town, manager, targets, score);
    }

    static Facts facts(Facts facts) {
        check(facts != null && facts.employees() != null && !facts.employees().isEmpty()
                && facts.employees().size() <= 5000, "每个乡镇需要 1–5000 条办理工号明细");
        String town = text(facts.town(), "乡镇", 80);
        var employees = new ArrayList<Employee>();
        for (Employee person : facts.employees()) {
            check(person != null && person.volumes() != null, "请填写人员及业务量");
            String id = text(person.id(), "办理工号", 64);
            String kind = text(person.kind(), "人员类型", 12);
            check(KINDS.contains(kind), id + " 的人员类型须为原有直销、新招直销或其他");
            var values = new LinkedHashMap<String, BigDecimal>();
            for (var entry : person.volumes().entrySet()) {
                String name = entry.getKey();
                check(VOLUMES.contains(name), "未知业务量字段：" + name);
                values.put(name, decimal(entry.getValue(), id + " · " + name, 2, 999999999L));
            }
            BigDecimal net = values.getOrDefault("宽带竣工", ZERO).subtract(values.getOrDefault("宽带续约", ZERO));
            check(net.signum() >= 0, id + " 的宽带续约不能超过竣工量");
            // 高销口径的“宽带、升档”可独立上报，空白时分别取剔除续约后的新增量、线下升档。
            values.putIfAbsent("宽带", net);
            values.putIfAbsent("升档", values.getOrDefault("线下升档", ZERO));
            // 单列显式填 0 也要保留，否则重新提交查询结果会错误启用默认值。
            values.entrySet().removeIf(entry -> entry.getValue().signum() == 0
                    && !entry.getKey().equals("宽带") && !entry.getKey().equals("升档"));
            employees.add(new Employee(id, kind, values));
        }
        employees.sort(Comparator.comparing(Employee::id));
        return new Facts(text(facts.unit(), "单位编码", 20), town,
                decimal(facts.vRate(), town + " · V网功能率（%）", 6, 100), facts.veto(), employees);
    }

    static Settings settings(Settings settings) {
        check(settings != null, "规则参数缺失");
        BigDecimal full = positive(settings.fullAmount(), "满分金额");
        BigDecimal pass = decimal(settings.passPct(), "起分线", 2, 100);
        BigDecimal gate = decimal(settings.vMinPct(), "V网功能率门槛", 2, 100);
        BigDecimal threshold = positive(settings.salesThreshold(), "高销门槛");
        BigDecimal min = decimal(settings.minAmount(), "保底金额", 2, 999999999999L);
        BigDecimal max = settings.maxAmount() == null ? null : positive(settings.maxAmount(), "封顶金额");
        check(max == null || min.compareTo(max) <= 0, "保底金额不能高于封顶金额");
        var points = parameters(settings.points(), METRICS, "分值");
        check(points.values().stream().reduce(ZERO, BigDecimal::add).compareTo(BigDecimal.valueOf(65)) == 0,
                "前八项分值须合计 65 分，微格直销另计 5 分");
        var weights = parameters(settings.weights(), VOLUMES, "高销权重");
        return new Settings(full, pass, gate, threshold, min, max, settings.vetoEnabled(), points, weights);
    }

    private static Map<String, BigDecimal> parameters(Map<String, BigDecimal> values, List<String> keys, String name) {
        check(values != null && values.keySet().equals(Set.copyOf(keys)), name + "存在缺失或未知项目");
        var parameters = new LinkedHashMap<String, BigDecimal>();
        for (String key : keys) parameters.put(key, decimal(values.get(key), key + name, 2, 10000));
        return parameters;
    }
}
