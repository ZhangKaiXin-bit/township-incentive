package app.bonus;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.ByteArrayInputStream;
import java.math.BigDecimal;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultMatcher;

import static app.bonus.Performance.*;
import static java.math.BigDecimal.*;
import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.hasItems;
import static org.springframework.http.MediaType.APPLICATION_JSON;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest(properties =
        "spring.datasource.url=jdbc:h2:mem:performance_flow;MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1")
@AutoConfigureMockMvc
class PerformanceFlowTest {
    private static final String API = "/api/bonus/performance";
    private static final String AUTH = "X-Bonus";

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;

    private String login(String login) throws Exception {
        var body = Map.of("login", login, "password", "Demo@2026");
        var response = mvc.perform(post("/api/bonus/login").contentType(APPLICATION_JSON)
                        .content(json.writeValueAsBytes(body)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.token").isNotEmpty())
                .andReturn().getResponse();
        return json.readTree(response.getContentAsByteArray()).get("token").asText();
    }

    private void submit(String token, String period, String path, Object body, ResultMatcher expected) throws Exception {
        var request = post(API + path).header(AUTH, token);
        if (period != null) request.param("period", period);
        if (body != null) request.contentType(APPLICATION_JSON).content(json.writeValueAsBytes(body));
        mvc.perform(request).andExpect(expected).andExpect(jsonPath("$.message").isNotEmpty());
    }

    private Overview overview(String token, String period) throws Exception {
        var response = mvc.perform(get(API).param("period", period).header(AUTH, token))
                .andExpect(status().isOk()).andReturn().getResponse();
        return json.readValue(response.getContentAsByteArray(), Overview.class);
    }

    private static Entry entry(Overview data, Goal goal) {
        return data.entries().stream().filter(row -> row.goal().key().equals(goal.key()))
                .findFirst().orElseThrow();
    }

    private static Goal goal(String unit, String town, BigDecimal branchScore) {
        var targets = new LinkedHashMap<String, BigDecimal>();
        METRICS.forEach(name -> targets.put(name, valueOf(100)));
        return new Goal(unit, town, "张明", targets, branchScore);
    }

    private static Map<String, Object> score(Goal goal, String points) {
        return Map.of("unit", goal.unit(), "town", goal.town(), "branchScore", new BigDecimal(points));
    }

    private static Facts facts(Goal goal, String id) {
        var employee = new Employee(id, "其他", Map.of("高套餐", valueOf(100)));
        return new Facts(goal.unit(), goal.town(), valueOf(60), false, List.of(employee));
    }

    @Test
    void lateZeroScoreFinalizesPayoutAndEditingGoalKeepsReportedScore() throws Exception {
        String north = login("north"), city = login("city"), period = "2032-01";
        var goal = goal("A01", "石桥镇", null);
        submit(north, period, "/goals", goal, status().isOk());
        var waiting = overview(north, period);
        assertThat(waiting.pending()).isTrue();
        assertThat(waiting.amount()).isNull();
        var initial = entry(waiting, goal);
        assertThat(initial.status()).isEqualTo("待导入完成值");
        assertThat(initial.facts()).isNull();
        assertThat(initial.result()).isNull();

        submit(city, period, "/facts", facts(goal, "001"), status().isOk());
        submit(north, period, "/branch-score", score(goal, "30.01"), status().isBadRequest());
        var pending = overview(city, period);
        assertThat(pending.pending()).isTrue();
        assertThat(pending.amount()).isNull();
        var partial = entry(pending, goal);
        assertThat(partial.status()).isEqualTo("待上报分公司分");
        assertThat(partial.result().uniformScore()).isEqualByComparingTo("10");
        assertThat(partial.result().branchScore()).isNull();
        assertThat(partial.result().totalScore()).isNull();
        assertThat(partial.result().payout()).isNull();

        submit(north, period, "/branch-score", score(goal, "0"), status().isOk());
        var complete = overview(city, period);
        assertThat(complete.pending()).isFalse();
        assertThat(complete.amount()).isEqualByComparingTo("300");
        var row = entry(complete, goal);
        assertThat(row.status()).isEqualTo("已测算");
        assertThat(row.result().branchScore()).isEqualByComparingTo(ZERO);
        assertThat(row.result().totalScore()).isEqualByComparingTo("10");
        assertThat(row.result().payout()).isEqualByComparingTo("300");

        submit(north, period, "/branch-score", score(goal, "12.34"), status().isOk());
        var edit = new Goal(goal.unit(), goal.town(), "李华", goal.targets(), null);
        submit(north, period, "/goals", edit, status().isOk());
        submit(city, period, "/recalculate", null, status().isOk());
        var updated = entry(overview(north, period), goal);
        assertThat(updated.goal().manager()).isEqualTo("李华");
        assertThat(updated.goal().branchScore()).isEqualByComparingTo("12.34");
        assertThat(updated.result().payout()).isEqualByComparingTo("670.20");
        mvc.perform(get("/api/bonus/data/batches").param("period", period).header(AUTH, city))
                .andExpect(status().isOk()).andExpect(jsonPath("$[*].action_type",
                        hasItems("perf_goals", "perf_score", "perf_facts", "perf_recalc")));
    }

    @Test
    void scopesTownsByUnitButEnforcesEmployeeOwnershipAcrossTheWholeMonth() throws Exception {
        String north = login("north"), south = login("south"), city = login("city"), period = "2032-02";
        var first = goal("A01", "新城镇", valueOf(30));
        var second = goal("A01", "田园镇", ZERO);
        var other = goal("A02", "新城镇", TEN);
        submit(north, period, "/goals", other, status().isForbidden());
        submit(north, period, "/goals", first, status().isOk());
        submit(north, period, "/goals", second, status().isOk());
        submit(south, period, "/goals", other, status().isOk());
        submit(north, period, "/branch-score", score(other, "1"), status().isForbidden());
        submit(north, period, "/facts", facts(first, "001"), status().isForbidden());
        submit(north, period, "/recalculate", null, status().isForbidden());

        submit(city, period, "/facts", facts(first, "001"), status().isOk());
        submit(city, period, "/facts", facts(second, "001"), status().isBadRequest());
        submit(city, period, "/facts", facts(other, "001"), status().isBadRequest());
        var partial = overview(city, period);
        assertThat(entry(partial, second).facts()).isNull();
        assertThat(entry(partial, other).facts()).isNull();
        assertThat(partial.amount()).isNull();

        submit(city, period, "/facts", facts(second, "002"), status().isOk());
        submit(city, period, "/facts", facts(other, "003"), status().isOk());
        var local = overview(north, period);
        assertThat(local.entries()).extracting(row -> row.goal().key())
                .containsExactlyInAnyOrder(first.key(), second.key());
        assertThat(local.amount()).isEqualByComparingTo("1500");
        assertThat(overview(city, period).amount()).isEqualByComparingTo("2100");

        submit(south, "2032-03", "/goals", other, status().isOk());
        submit(city, "2032-03", "/facts", facts(other, "001"), status().isOk());
    }

    private static Settings withFullAmount(Settings base, int amount) {
        return new Settings(valueOf(amount), base.passPct(), base.vMinPct(), base.salesThreshold(),
                base.minAmount(), base.maxAmount(), base.vetoEnabled(), base.points(), base.weights());
    }

    @Test
    void editingRuleKeepsHistoryAndBlocksMixedVersionTotalsAndExportUntilRecalculation() throws Exception {
        String north = login("north"), city = login("city"), admin = login("admin"), period = "2032-05";
        var base = overview(admin, period).rule();
        assertThat(base.since()).isEqualTo("1000-01");
        assertThat(base.until()).isEqualTo("9999-12");
        var request = new Rule(0, period, "2032-06", withFullAmount(base.settings(), 2000));
        submit(city, null, "/rules", request, status().isForbidden());
        submit(admin, null, "/rules", request, status().isOk());
        var created = overview(city, period).rule();
        assertThat(created.version()).isGreaterThan(base.version());
        assertThat(overview(city, "2032-06").rule()).isEqualTo(created);

        var first = goal("A01", "河西镇", ZERO);
        var second = goal("A01", "河东镇", ZERO);
        submit(north, period, "/goals", first, status().isOk());
        submit(north, period, "/goals", second, status().isOk());
        submit(city, period, "/facts", facts(first, "001"), status().isOk());
        submit(city, period, "/facts", facts(second, "002"), status().isOk());
        assertThat(overview(city, period).amount()).isEqualByComparingTo("400");

        var revised = withFullAmount(created.settings(), 4000);
        var moved = new Rule(created.version(), "2032-04", period, revised);
        submit(admin, null, "/rules", moved, status().is4xxClientError());
        submit(admin, null, "/rules", new Rule(created.version(), period, period, revised), status().isOk());
        var stale = overview(city, period);
        var active = stale.rule();
        assertThat(active.version()).isGreaterThan(created.version());
        assertThat(active.settings().fullAmount()).isEqualByComparingTo("4000");
        assertThat(overview(city, "2032-06").rule()).isEqualTo(base);
        assertThat(stale.pending()).isTrue();
        assertThat(stale.amount()).isNull();
        assertThat(stale.entries()).hasSize(2).allSatisfy(row -> {
            assertThat(row.status()).isEqualTo("待重算");
            assertThat(row.result()).isNull();
        });
        var history = mvc.perform(get(API + "/rules").header(AUTH, admin))
                .andExpect(status().isOk()).andReturn().getResponse();
        assertThat(json.readValue(history.getContentAsByteArray(), Rule[].class)).contains(base, created, active);

        // 只补报一个乡镇，另一乡镇仍有旧版快照，不能部分合计或导出。
        submit(north, period, "/branch-score", score(first, "10"), status().isOk());
        var mixed = overview(city, period);
        assertThat(entry(mixed, first).result().version()).isEqualTo(active.version());
        assertThat(entry(mixed, second).status()).isEqualTo("待重算");
        assertThat(mixed.pending()).isTrue();
        assertThat(mixed.amount()).isNull();
        mvc.perform(get(API + "/excel/results").header(AUTH, city).param("period", period))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.message").isNotEmpty());

        submit(admin, period, "/recalculate", null, status().isOk());
        var finalData = overview(city, period);
        assertThat(finalData.pending()).isFalse();
        assertThat(finalData.amount()).isEqualByComparingTo("1200");
        assertThat(finalData.entries()).hasSize(2).allSatisfy(row -> {
            assertThat(row.status()).isEqualTo("已测算");
            assertThat(row.result().version()).isEqualTo(active.version());
        });
        var exported = exportedPayouts(download(city, period, "results"), active.version());
        assertThat(exported).isEqualTo(Map.of(first.town(), 800.0, second.town(), 400.0));
    }

    private static Map<String, Double> exportedPayouts(byte[] bytes, int version) throws Exception {
        var payouts = new LinkedHashMap<String, Double>();
        try (var book = new XSSFWorkbook(new ByteArrayInputStream(bytes))) {
            var sheet = book.getSheetAt(0);
            var columns = new LinkedHashMap<String, Integer>();
            sheet.getRow(0).forEach(cell -> columns.put(cell.getStringCellValue(), cell.getColumnIndex()));
            assertThat(columns).containsKeys("乡镇", "计提金额", "规则版本");
            for (int i = 1; i <= sheet.getLastRowNum(); i++) {
                var row = sheet.getRow(i);
                String town = row.getCell(columns.get("乡镇")).getStringCellValue();
                assertThat(row.getCell(columns.get("规则版本")).getNumericCellValue()).as(town).isEqualTo((double) version);
                assertThat(payouts).doesNotContainKey(town);
                payouts.put(town, row.getCell(columns.get("计提金额")).getNumericCellValue());
            }
        }
        return payouts;
    }

    private byte[] download(String token, String period, String type) throws Exception {
        return mvc.perform(get(API + "/excel/" + type).header(AUTH, token).param("period", period))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsByteArray();
    }

    private <T> T[] importTemplate(String token, String period, String type, Class<T[]> itemsType) throws Exception {
        var before = overview(token, period);
        var file = new MockMultipartFile("file", type + ".xlsx", "application/octet-stream",
                download(token, period, type));
        var preview = mvc.perform(multipart(API + "/import/" + type).file(file).header(AUTH, token)
                        .param("period", period).param("preview", "true"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.mapping").isMap())
                .andExpect(jsonPath("$.items").isNotEmpty()).andReturn().getResponse();
        var items = json.treeToValue(json.readTree(preview.getContentAsByteArray()).get("items"), itemsType);
        assertThat(overview(token, period)).isEqualTo(before);

        mvc.perform(multipart(API + "/import/" + type).file(file).header(AUTH, token)
                        .param("period", period).param("preview", "false"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.message").isNotEmpty());
        return items;
    }

    @Test
    void templatePreviewsDoNotPersistUntilConfirmed() throws Exception {
        String north = login("north"), city = login("city"), period = "2032-07";
        var goals = importTemplate(north, period, "goals", Goal[].class);
        assertThat(overview(north, period).entries()).extracting(Entry::goal).containsExactlyInAnyOrder(goals);
        var facts = importTemplate(city, period, "facts", Facts[].class);
        assertThat(overview(city, period).entries()).extracting(Entry::facts).containsExactlyInAnyOrder(facts);
    }

    @Test
    void lowVRateOnlyRemovesFourPointsAndThePayoutRemainsInTheExport() throws Exception {
        String south = login("south"), city = login("city"), period = "2033-01";
        var goal = importTemplate(south, period, "goals", Goal[].class)[0];
        Facts data = importTemplate(city, period, "facts", Facts[].class)[0];
        assertThat(data.vRate()).isEqualByComparingTo("59");
        assertThat(data.veto()).isFalse();
        var result = entry(overview(city, period), goal).result();
        assertThat(result.breakdown().items()).filteredOn(item -> item.name().equals("V网"))
                .singleElement().satisfies(item -> assertThat(item.score()).isEqualByComparingTo(ZERO));
        assertThat(result.uniformScore()).isEqualByComparingTo("66");
        assertThat(result.branchScore()).isEqualByComparingTo("30");
        assertThat(result.totalScore()).isEqualByComparingTo("96");
        assertThat(result.payout()).isEqualByComparingTo("2880");
        assertThat(exportedPayouts(download(city, period, "results"), result.version()))
                .containsEntry(goal.town(), 2880.0);

        Facts atThreshold = new Facts(data.unit(), data.town(), valueOf(60), false, data.employees());
        submit(city, period, "/facts", atThreshold, status().isOk());
        assertThat(overview(city, period).amount()).isEqualByComparingTo("3000");
    }
}
