package app.bonus;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static app.bonus.Performance.*;
import static java.math.BigDecimal.ZERO;

/** 先按办理工号计算高销，再聚合乡镇业务量。每项四舍五入到 0.01 分后求和。 */
final class Scoring {
    private Scoring() {}

    private static final BigDecimal TEAM_STEP = new BigDecimal("2.5");
    private static final BigDecimal TEAM_MAX = BigDecimal.valueOf(5);

    static Settings defaults() {
        var points = new LinkedHashMap<String, BigDecimal>();
        int[] marks = {10, 10, 10, 6, 6, 9, 10, 4};
        for (int i = 0; i < METRICS.size(); i++) {
            points.put(METRICS.get(i), BigDecimal.valueOf(marks[i]));
        }
        var weights = new LinkedHashMap<String, BigDecimal>();
        for (String product : VOLUMES) {
            BigDecimal weight = switch (product) {
                case "FTTR", "云电脑", "AI云手机" -> BigDecimal.valueOf(3);
                case "高套餐", "商客宽带", "C宽", "医保宝", "ETC", "AI台灯" -> BigDecimal.valueOf(2);
                case "号卡", "宽带", "WiFi", "家庭安防", "大屏点播" -> BigDecimal.ONE;
                case "副卡", "升档", "高清电视", "智家新产品" -> new BigDecimal("0.5");
                case "V网" -> new BigDecimal("0.2");
                default -> ZERO;
            };
            weights.put(product, weight);
        }
        return new Settings(BigDecimal.valueOf(3000), BigDecimal.valueOf(50), BigDecimal.valueOf(60),
                BigDecimal.valueOf(30), ZERO, null, true, points, weights);
    }

    private static Metric metric(String name, BigDecimal target, BigDecimal actual,
                                 BigDecimal vRate, Settings settings) {
        BigDecimal maximum = settings.points().get(name);
        BigDecimal scaled = actual.movePointRight(2);
        // 门槛按原始值比较，避免四舍五入将 49.9999% 判为达标。
        BigDecimal rate = scaled.divide(target, 6, RoundingMode.HALF_UP);
        BigDecimal score = ZERO;
        String note;
        if (name.equals("V网") && vRate.compareTo(settings.vMinPct()) < 0) {
            note = "功能率低于 " + settings.vMinPct().toPlainString() + "%，仅V网记零";
        } else if (scaled.compareTo(target.multiply(settings.passPct())) < 0) {
            note = "未达起分线";
        } else if (actual.compareTo(target) >= 0) {
            score = maximum;
            note = "满分";
        } else {
            score = maximum.multiply(actual).divide(target, 2, RoundingMode.HALF_UP);
            note = "线性计分";
        }
        return new Metric(name, target, actual, rate, maximum, score, note);
    }

    private static Sales sales(Employee employee, Settings settings) {
        Map<String, BigDecimal> values = employee.volumes();
        BigDecimal weighted = ZERO;
        for (var weight : settings.weights().entrySet()) {
            weighted = weighted.add(values.getOrDefault(weight.getKey(), ZERO).multiply(weight.getValue()));
        }
        boolean sold = values.values().stream().anyMatch(value -> value.signum() > 0);
        boolean high = !employee.kind().equals("其他") && weighted.compareTo(settings.salesThreshold()) >= 0;
        return new Sales(employee.id(), employee.kind(), weighted, sold, high);
    }

    static Result calculate(Goal goal, Facts facts, Rule rule) {
        Settings settings = rule.settings();
        var totals = new LinkedHashMap<String, BigDecimal>();
        var sales = new ArrayList<Sales>();
        int existing = 0;
        int recruited = 0;
        int highSellers = 0;
        for (Employee employee : facts.employees()) {
            employee.volumes().forEach((key, value) -> totals.merge(key, value, BigDecimal::add));
            Sales person = sales(employee, settings);
            sales.add(person);
            if (person.kind().equals("原有直销")) existing++;
            if (person.kind().equals("新招直销") && person.sold()) recruited++;
            if (person.high()) highSellers++;
        }
        totals.put("宽带新增", totals.getOrDefault("宽带竣工", ZERO).subtract(totals.getOrDefault("宽带续约", ZERO)));
        totals.put("泛屏", totals.getOrDefault("云电脑", ZERO).add(totals.getOrDefault("灵犀屏", ZERO))
                .add(totals.getOrDefault("投影仪", ZERO)));
        boolean recruitMode = existing < 2;
        int count = recruitMode ? recruited : highSellers;
        BigDecimal team = TEAM_STEP.multiply(BigDecimal.valueOf(count)).min(TEAM_MAX);
        String teamNote = (recruitMode ? "新招有销 " : "直销高销 ") + count + " 人";
        BigDecimal uniform = team;
        List<Metric> items = new ArrayList<>();
        for (String name : METRICS) {
            Metric item = metric(name, goal.targets().get(name), totals.getOrDefault(name, ZERO),
                    facts.vRate(), settings);
            items.add(item);
            uniform = uniform.add(item.score());
        }

        // 未上报和上报零分代表不同状态。只有已上报的乡镇才产生最终金额。
        BigDecimal total = null;
        BigDecimal payout = null;
        String reason = "待上报分公司分";
        if (goal.branchScore() != null) {
            total = uniform.add(goal.branchScore());
            BigDecimal raw = settings.fullAmount().multiply(total).movePointLeft(2);
            BigDecimal amount = raw.max(settings.minAmount());
            if (settings.maxAmount() != null) amount = amount.min(settings.maxAmount());
            reason = "按分计提";
            if (amount.compareTo(raw) < 0) reason = "封顶";
            if (amount.compareTo(raw) > 0) reason = "保底";
            if (settings.vetoEnabled() && facts.veto()) {
                amount = ZERO;
                reason = "否决";
            }
            payout = amount.setScale(2, RoundingMode.HALF_UP);
        }
        var breakdown = new Breakdown(items, sales, existing, recruited, highSellers, team, teamNote, reason);
        return new Result(rule.version(), uniform, goal.branchScore(), total, payout, breakdown);
    }
}
