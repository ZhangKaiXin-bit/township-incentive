package app.bonus;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;

/** 一个月内，每个分公司按乡镇填报一份负责人考核。 */
final class Performance {
    private Performance() {}

    static final List<String> METRICS = List.of(
            "高套餐", "宽带新增", "FTTR", "新业务", "权益", "泛屏", "线下升档", "V网");
    static final List<String> VOLUMES = List.of(
            "高套餐", "宽带竣工", "宽带续约", "FTTR", "新业务", "权益", "云电脑", "灵犀屏", "投影仪",
            "线下升档", "V网", "AI云手机", "商客宽带", "C宽", "医保宝", "ETC", "AI台灯",
            "号卡", "宽带", "WiFi", "家庭安防", "大屏点播", "副卡", "升档", "高清电视", "智家新产品");
    static final List<String> KINDS = List.of("原有直销", "新招直销", "其他");

    record Key(String unit, String town) {}

    record Goal(String unit, String town, String manager, Map<String, BigDecimal> targets,
                BigDecimal branchScore) {
        Key key() { return new Key(unit, town); }
    }

    record Employee(String id, String kind, Map<String, BigDecimal> volumes) {}

    record Facts(String unit, String town, BigDecimal vRate, boolean veto, List<Employee> employees) {
        Key key() { return new Key(unit, town); }
    }

    record Settings(BigDecimal fullAmount, BigDecimal passPct, BigDecimal vMinPct,
                    BigDecimal salesThreshold, BigDecimal minAmount, BigDecimal maxAmount,
                    boolean vetoEnabled, Map<String, BigDecimal> points, Map<String, BigDecimal> weights) {}

    record Rule(int version, String since, String until, Settings settings) {}

    record Metric(String name, BigDecimal target, BigDecimal actual, BigDecimal rate,
                  BigDecimal max, BigDecimal score, String note) {}

    record Sales(String id, String kind, BigDecimal weighted, boolean sold, boolean high) {}

    record Breakdown(List<Metric> items, List<Sales> sales, int existing, int recruited,
                     int highSellers, BigDecimal teamScore, String teamNote, String reason) {}

    record Result(int version, BigDecimal uniformScore, BigDecimal branchScore, BigDecimal totalScore,
                  BigDecimal payout, Breakdown breakdown) {}

    record Entry(String title, Goal goal, Facts facts, Result result, String batch, String status) {}

    record Overview(String period, Rule rule, List<Entry> entries, List<String> metrics,
                    List<String> volumes, List<String> kinds, boolean pending, BigDecimal amount) {}
}
