package app.bonus;

import java.math.BigDecimal;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import static app.bonus.Performance.*;
import static java.math.BigDecimal.*;
import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;

class ScoringTest {
    private static final Rule DEFAULT = new Rule(1, "1000-01", "9999-12", Scoring.defaults());

    private static Goal goal(BigDecimal branchScore) {
        return goal(branchScore, 100);
    }

    private static Goal goal(BigDecimal branchScore, int highPlanTarget) {
        var targets = new LinkedHashMap<String, BigDecimal>();
        METRICS.forEach(name -> targets.put(name, valueOf(100)));
        targets.put("高套餐", valueOf(highPlanTarget));
        return PerformanceInput.goal(new Goal("A01", "石桥镇", "张明", targets, branchScore));
    }

    private static Facts facts(BigDecimal vRate, boolean veto, Employee... employees) {
        return PerformanceInput.facts(new Facts("A01", "石桥镇", vRate, veto, List.of(employees)));
    }

    private static Metric metric(Result result, String name) {
        return result.breakdown().items().stream().filter(item -> item.name().equals(name))
                .findFirst().orElseThrow();
    }

    @ParameterizedTest
    @CsvSource({
            "59.999999, 120, 0",
            "60, 49.99, 0",
            "60, 50, 2",
            "60, 75, 3",
            "100, 120, 4"
    })
    void vNetworkGateIsIndependentOfTargetCompletion(BigDecimal vRate, BigDecimal actual, BigDecimal points) {
        var employee = new Employee("001", "其他", Map.of("高套餐", valueOf(100), "V网", actual));
        var result = Scoring.calculate(goal(ZERO), facts(vRate, false, employee), DEFAULT);

        assertThat(metric(result, "V网").rate()).isEqualByComparingTo(actual);
        assertThat(metric(result, "V网").score()).isEqualByComparingTo(points);
        assertThat(metric(result, "高套餐").score()).isEqualByComparingTo(TEN);
        assertThat(result.uniformScore()).isEqualByComparingTo(TEN.add(points));
    }

    @ParameterizedTest
    @ValueSource(strings = {"-0.000001", "100.000001"})
    void rejectsOutOfRangeFunctionRate(String rate) {
        var employee = new Employee("001", "其他", Map.of("V网", ONE));
        var error = assertThrows(BonusProblem.class, () -> facts(new BigDecimal(rate), false, employee));
        assertThat(error.status).isEqualTo(400);
    }

    @ParameterizedTest
    @ValueSource(strings = {"-0.01", "30.01", "12.345"})
    void rejectsInvalidBranchScoresOnGoal(String score) {
        var error = assertThrows(BonusProblem.class, () -> goal(new BigDecimal(score)));
        assertThat(error.status).isEqualTo(400);
    }

    @Test
    void aggregatesNetBroadbandAndThreeScreenProductsAndPaysThreeThousandAtFullScore() {
        var first = new Employee("001", "新招直销", Map.of(
                "高套餐", valueOf(60), "宽带竣工", valueOf(80), "宽带续约", valueOf(20),
                "FTTR", valueOf(100), "新业务", valueOf(100), "云电脑", valueOf(20)));
        var second = new Employee("002", "新招直销", Map.of(
                "高套餐", valueOf(40), "宽带竣工", valueOf(40), "权益", valueOf(100),
                "灵犀屏", valueOf(30), "线下升档", valueOf(100), "V网", valueOf(100)));
        var third = new Employee("003", "新招直销", Map.of("投影仪", valueOf(50)));
        var result = Scoring.calculate(goal(valueOf(30)), facts(valueOf(60), false, first, second, third), DEFAULT);

        assertThat(result.breakdown().items()).hasSize(8).allSatisfy(item -> {
            assertThat(item.actual()).as(item.name()).isEqualByComparingTo("100");
            assertThat(item.score()).as(item.name()).isEqualByComparingTo(item.max());
        });
        assertThat(result.breakdown().recruited()).isEqualTo(3);
        assertThat(result.breakdown().teamScore()).isEqualByComparingTo("5");
        assertThat(result.uniformScore()).isEqualByComparingTo("70");
        assertThat(result.branchScore()).isEqualByComparingTo("30");
        assertThat(result.totalScore()).isEqualByComparingTo("100");
        assertThat(result.payout()).isEqualByComparingTo("3000");
    }

    @Test
    void checksUnroundedThresholdAndRoundsEachLinearScoreBeforeSumming() {
        // 1499999.99 / 3000000 显示为 50.000000%，实际未到起分线。
        var goal = goal(ZERO, 3_000_000);
        var employee = new Employee("001", "其他", Map.of(
                "高套餐", new BigDecimal("1499999.99"), "宽带竣工", new BigDecimal("56.25"),
                "FTTR", new BigDecimal("56.25"), "新业务", valueOf(150)));
        var result = Scoring.calculate(goal, facts(ZERO, false, employee), DEFAULT);

        assertThat(metric(result, "高套餐").score()).isEqualByComparingTo(ZERO);
        assertThat(metric(result, "宽带新增").score()).isEqualByComparingTo("5.63");
        assertThat(metric(result, "FTTR").score()).isEqualByComparingTo("5.63");
        assertThat(metric(result, "新业务").score()).isEqualByComparingTo("6");
        assertThat(result.uniformScore()).isEqualByComparingTo("17.26");
        assertThat(result.payout()).isEqualByComparingTo("517.80");
    }

    @Test
    void belowTwoExistingSellersCountsOnlyRecruitsWithAnySaleEvenAtZeroWeight() {
        var facts = facts(ZERO, false,
                new Employee("001", "原有直销", Map.of()),
                new Employee("002", "新招直销", Map.of("权益", ONE)),
                new Employee("003", "新招直销", Map.of("号卡", ZERO)),
                new Employee("004", "其他", Map.of("FTTR", valueOf(20))));
        var detail = Scoring.calculate(goal(ZERO), facts, DEFAULT).breakdown();

        assertThat(detail.existing()).isEqualTo(1);
        assertThat(detail.recruited()).isEqualTo(1);
        assertThat(detail.highSellers()).isZero();
        assertThat(detail.teamScore()).isEqualByComparingTo("2.5");
    }

    @ParameterizedTest
    @CsvSource({"原有直销, 新招直销", "新招直销, 原有直销"})
    void twoExistingSellersTriggerPerEmployeeHighSalesScoring(String lowKind, String highKind) {
        // 8×3 + 2×2 + (3−2)×1 + 1×0.5 + 2×0.2 = 29.9，不能合并另一工号的销量。
        var facts = facts(ZERO, false,
                new Employee("001", "原有直销", Map.of("FTTR", valueOf(8), "高套餐", valueOf(2),
                        "宽带竣工", valueOf(3), "宽带续约", valueOf(2), "线下升档", ONE, "V网", valueOf(2))),
                new Employee("002", lowKind, Map.of("号卡", ONE)),
                new Employee("003", highKind, Map.of("AI云手机", TEN)),
                new Employee("004", "新招直销", Map.of("号卡", ONE)),
                new Employee("005", "其他", Map.of("FTTR", valueOf(20))));
        var detail = Scoring.calculate(goal(ZERO), facts, DEFAULT).breakdown();

        assertThat(detail.existing()).isEqualTo(2);
        assertThat(detail.recruited()).isEqualTo(2);
        assertThat(detail.sales()).filteredOn(sale -> sale.id().equals("001")).singleElement()
                .satisfies(sale -> assertThat(sale.weighted()).isEqualByComparingTo("29.9"));
        assertThat(detail.sales()).filteredOn(Sales::high).extracting(Sales::id).containsExactly("003");
        assertThat(detail.highSellers()).isEqualTo(1);
        assertThat(detail.teamScore()).isEqualByComparingTo("2.5");
    }

    @ParameterizedTest
    @CsvSource({
            "10, false, true, 600",
            "30, false, true, 800",
            "10, true,  true, 0",
            "30, true,  true, 0",
            "10, true,  false, 600"
    })
    void vetoOverridesFloorAndCapWhenEnabled(BigDecimal score, boolean veto, boolean enabled, BigDecimal payout) {
        var base = Scoring.defaults();
        var settings = new Settings(base.fullAmount(), base.passPct(), base.vMinPct(), base.salesThreshold(),
                valueOf(600), valueOf(800), enabled, base.points(), base.weights());
        var rule = new Rule(2, "2032-01", "2032-12", PerformanceInput.settings(settings));
        var facts = facts(ZERO, veto, new Employee("001", "其他", Map.of()));
        var result = Scoring.calculate(goal(score), facts, rule);

        assertThat(result.totalScore()).isEqualByComparingTo(score);
        assertThat(result.payout()).isEqualByComparingTo(payout);
    }
}
