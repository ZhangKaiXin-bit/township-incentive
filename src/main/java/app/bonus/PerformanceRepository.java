package app.bonus;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import app.bonus.BonusAccess.User;
import static app.bonus.Performance.*;

@Repository
class PerformanceRepository {
    private final JdbcTemplate db;
    private final ObjectMapper json;

    PerformanceRepository(JdbcTemplate db, ObjectMapper json) {
        this.db = db;
        this.json = json;
    }

    private String encode(Object value) {
        try {
            return json.writeValueAsString(value);
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException("无法保存绩效数据", ex);
        }
    }

    private <T> T decode(String source, TypeReference<T> type) {
        try {
            return json.readValue(source, type);
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException("无法读取绩效数据", ex);
        }
    }

    List<Rule> rules() {
        return db.query("SELECT * FROM bn_perf_rule ORDER BY ver DESC", (rs, i) ->
                new Rule(rs.getInt("ver"), rs.getString("since_month"), rs.getString("until_month"),
                        decode(rs.getString("settings"), new TypeReference<Settings>() {})));
    }

    void addRule(Rule rule, String actor) {
        db.update("INSERT INTO bn_perf_rule(ver,since_month,until_month,settings,actor) VALUES(?,?,?,?,?)",
                rule.version(), rule.since(), rule.until(), encode(rule.settings()), actor);
    }

    private static BigDecimal normalized(BigDecimal value) {
        if (value == null) return null;
        BigDecimal simple = value.stripTrailingZeros();
        return simple.scale() < 0 ? simple.setScale(0) : simple;
    }

    /** 分公司查询在 SQL 层限制范围，人员明细按当月一次读取，避免每个乡镇重复查库。 */
    Map<Key, Entry> entries(User user, String period, Rule active) {
        String scope = user.branch() ? " AND g.unit_code=?" : "";
        Object[] args = user.branch() ? new Object[]{period, user.unit()} : new Object[]{period};
        var personnel = new LinkedHashMap<Key, List<Employee>>();
        db.query("SELECT * FROM bn_perf_worker g WHERE g.period_key=?" + scope + " ORDER BY employee_id", rs -> {
            Key key = new Key(rs.getString("unit_code"), rs.getString("town"));
            var volumes = decode(rs.getString("volumes"), new TypeReference<Map<String, BigDecimal>>() {});
            var worker = new Employee(rs.getString("employee_id"), rs.getString("kind"), volumes);
            personnel.computeIfAbsent(key, k -> new ArrayList<>()).add(worker);
        }, args);
        String sql = """
                SELECT g.unit_code, g.town, g.manager, g.targets, g.branch_score, u.title,
                       f.v_rate, f.veto_flag, r.ver, r.uniform_score, r.total_score, r.payout,
                       r.breakdown, COALESCE(r.batch_id,g.batch_id) AS batch_id
                FROM bn_perf_goal g JOIN bn_unit u ON g.unit_code=u.code
                LEFT JOIN bn_perf_fact f ON g.period_key=f.period_key AND g.unit_code=f.unit_code AND g.town=f.town
                LEFT JOIN bn_perf_result r ON g.period_key=r.period_key AND g.unit_code=r.unit_code AND g.town=r.town
                WHERE g.period_key=?
                """ + scope + " ORDER BY g.unit_code,g.town";
        Map<Key, Entry> rows = new LinkedHashMap<>();
        db.query(sql, rs -> {
            var targets = decode(rs.getString("targets"), new TypeReference<Map<String, BigDecimal>>() {});
            Goal goal = new Goal(rs.getString("unit_code"), rs.getString("town"), rs.getString("manager"),
                    targets, normalized(rs.getBigDecimal("branch_score")));
            Facts facts = null;
            Result result = null;
            String status = "待导入完成值";
            if (rs.getBigDecimal("v_rate") != null) {
                facts = new Facts(goal.unit(), goal.town(), normalized(rs.getBigDecimal("v_rate")),
                        rs.getBoolean("veto_flag"), personnel.getOrDefault(goal.key(), List.of()));
                status = "待重算";
                // 旧快照保留在库中，但不进入当前规则的页面或导出。
                if (rs.getInt("ver") == active.version()) {
                    result = new Result(active.version(), rs.getBigDecimal("uniform_score"), goal.branchScore(),
                            rs.getBigDecimal("total_score"), rs.getBigDecimal("payout"),
                            decode(rs.getString("breakdown"), new TypeReference<Breakdown>() {}));
                    status = result.payout() == null ? "待上报分公司分" : "已测算";
                }
            }
            rows.put(goal.key(), new Entry(rs.getString("title"), goal, facts, result, rs.getString("batch_id"), status));
        }, args);
        return rows;
    }

    void saveGoal(String period, Goal goal, String batch) {
        db.update("DELETE FROM bn_perf_goal WHERE period_key=? AND unit_code=? AND town=?",
                period, goal.unit(), goal.town());
        db.update("""
                INSERT INTO bn_perf_goal(period_key,unit_code,town,manager,targets,branch_score,batch_id)
                VALUES(?,?,?,?,?,?,?)
                """, period, goal.unit(), goal.town(), goal.manager(), encode(goal.targets()), goal.branchScore(), batch);
    }

    void replaceFacts(String period, List<Facts> facts, String batch) {
        // 先清理同批乡镇的旧工号归属，让人员在本批乡镇间调动时不依赖行顺序。
        db.batchUpdate("DELETE FROM bn_perf_worker WHERE period_key=? AND unit_code=? AND town=?",
                facts, 200, (ps, f) -> {
                    ps.setString(1, period);
                    ps.setString(2, f.unit());
                    ps.setString(3, f.town());
                });
        for (Facts f : facts) {
            db.update("DELETE FROM bn_perf_fact WHERE period_key=? AND unit_code=? AND town=?", period, f.unit(), f.town());
            db.update("""
                    INSERT INTO bn_perf_fact(period_key,unit_code,town,v_rate,veto_flag,batch_id)
                    VALUES(?,?,?,?,?,?)
                    """, period, f.unit(), f.town(), f.vRate(), f.veto() ? 1 : 0, batch);
            db.batchUpdate("""
                    INSERT INTO bn_perf_worker(period_key,unit_code,town,employee_id,kind,volumes)
                    VALUES(?,?,?,?,?,?)
                    """, f.employees(), 200, (ps, person) -> {
                        ps.setString(1, period);
                        ps.setString(2, f.unit());
                        ps.setString(3, f.town());
                        ps.setString(4, person.id());
                        ps.setString(5, person.kind());
                        ps.setString(6, encode(person.volumes()));
                    });
        }
    }

    void saveResult(String period, Goal goal, Result result, String batch) {
        db.update("DELETE FROM bn_perf_result WHERE period_key=? AND unit_code=? AND town=?",
                period, goal.unit(), goal.town());
        db.update("""
                INSERT INTO bn_perf_result(period_key,unit_code,town,ver,uniform_score,branch_score,
                                           total_score,payout,breakdown,batch_id)
                VALUES(?,?,?,?,?,?,?,?,?,?)
                """, period, goal.unit(), goal.town(), result.version(), result.uniformScore(), result.branchScore(),
                result.totalScore(), result.payout(), encode(result.breakdown()), batch);
    }
}
