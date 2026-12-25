package app.bonus;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;

import app.bonus.BonusAccess.User;
import static app.bonus.BonusProblem.*;

/** 兼容已有单指标数据与 /api/bonus 接口。与百分制考核分别存储、分别重算。 */
@Service
class LegacyBonusService {
    record Item(String code, BigDecimal amount, int veto) {}

    private final BonusAccess access;
    private final BonusRepository repository;
    private final JdbcTemplate db;

    LegacyBonusService(BonusAccess access, BonusRepository repository, JdbcTemplate db) {
        this.access = access;
        this.repository = repository;
        this.db = db;
    }

    private List<Map<String, Object>> data(User user, String type, String period) {
        String table = switch (type) {
            case "goals" -> "bn_goal";
            case "facts" -> "bn_fact";
            case "results" -> "bn_result";
            default -> throw new BonusProblem(404, "未知数据集");
        };
        String sql = "SELECT d.*, u.title FROM " + table
                + " d JOIN bn_unit u ON d.unit_code=u.code WHERE d.period_key=?";
        return user.branch() ? repository.rows(sql + " AND d.unit_code=?", period, user.unit())
                : repository.rows(sql + " ORDER BY d.unit_code", period);
    }

    // 有的旧库在升级前已经混用版本，同版本参数修改则由单独的待重算标记识别。
    private boolean pending(String period) {
        if (!repository.rows("SELECT 1 FROM bn_legacy_pending WHERE period_key=?", period).isEmpty()) return true;
        return !repository.rows("""
                SELECT 1 FROM bn_result WHERE period_key=? AND ver <> COALESCE(
                    (SELECT ver FROM bn_policy WHERE since_month<=? AND until_month>=?
                     ORDER BY since_month DESC LIMIT 1), -1) LIMIT 1
                """, period, period, period).isEmpty();
    }

    @Transactional(readOnly = true)
    public Object query(String token, String type, String period) {
        User user = access.auth(token);
        return switch (type) {
            case "units" -> repository.units(user);
            case "rules" -> repository.rows("SELECT * FROM bn_policy ORDER BY since_month DESC");
            case "accounts" -> {
                access.auth(token, "ADMIN");
                yield repository.rows("SELECT login,kind,unit_code,enabled FROM bn_account ORDER BY login");
            }
            case "logs" -> {
                access.auth(token, "ADMIN");
                yield repository.rows("SELECT * FROM bn_audit ORDER BY id DESC LIMIT 500");
            }
            case "batches" -> {
                access.auth(token, "CITY", "ADMIN");
                yield repository.rows("SELECT * FROM bn_batch WHERE period_key=? ORDER BY created_at DESC", period);
            }
            case "results" -> {
                var rows = data(user, type, period);
                if (!rows.isEmpty() && pending(period)) rows.forEach(row -> row.put("stale", true));
                yield rows;
            }
            default -> data(user, type, period);
        };
    }

    static BigDecimal number(String value, String label) {
        check(value != null && value.matches("\\d{1,14}(\\.\\d{1,2})?"), label + "须为非负数，最多14位整数、2位小数");
        return new BigDecimal(value);
    }

    @Transactional
    public Object rule(String token, Map<String, String> fields) {
        repository.lock();
        User admin = access.auth(token, "ADMIN");
        String from = month(fields.get("since_month"));
        String until = month(fields.get("until_month"));
        check(from.compareTo(until) <= 0, "生效期间倒置");
        String version = Objects.toString(fields.get("ver"), "");
        check(version.matches("\\d{0,8}"), "版本号错误");
        boolean fresh = version.isEmpty();
        int ver = fresh ? db.queryForObject("SELECT COALESCE(MAX(ver),0)+1 FROM bn_policy", Integer.class)
                : Integer.parseInt(version);
        var before = repository.rows("SELECT * FROM bn_policy WHERE ver=?", ver);
        check(fresh || !before.isEmpty(), "版本不存在");
        check(repository.rows("SELECT ver FROM bn_policy WHERE since_month=? AND ver<>?", from, ver).isEmpty(),
                "生效首月已存在，请编辑原版本");
        List<Object> args = new ArrayList<>(List.of(ver, from, until));
        for (String key : List.of("base_amt", "low_pct", "high_pct", "low_mult", "mid_mult", "high_mult", "min_amt", "max_amt")) {
            BigDecimal x = number(fields.get(key), key);
            if (!key.endsWith("amt")) check(x.compareTo(new BigDecimal("10000")) <= 0, "阈值或系数过大");
            args.add(x);
        }
        check(((BigDecimal) args.get(4)).compareTo((BigDecimal) args.get(5)) < 0, "上阶阈值必须大于下阶");
        check(((BigDecimal) args.get(9)).compareTo((BigDecimal) args.get(10)) <= 0, "保底不能高于封顶");
        check(Arrays.asList("0", "1").contains(fields.get("veto_on")), "请选择否决开关");
        args.add(Integer.parseInt(fields.get("veto_on")));
        if (!fresh) {
            db.update("""
                    INSERT INTO bn_legacy_pending(period_key)
                    SELECT DISTINCT period_key FROM bn_result WHERE ver=?
                    AND period_key NOT IN (SELECT period_key FROM bn_legacy_pending)
                    """, ver);
            db.update("DELETE FROM bn_policy WHERE ver=?", ver);
        }
        db.update("INSERT INTO bn_policy VALUES(?,?,?,?,?,?,?,?,?,?,?,?)", args.toArray());
        repository.log(admin.login(), "单指标规则保存", before + " -> " + args);
        return Map.of("ver", ver, "message", "已保存，已有结果请按期间重算");
    }

    private void validate(User user, String type, String period, List<Item> items) {
        var allowed = repository.units(user);
        var seen = new HashSet<String>();
        boolean same = true;
        boolean goal = type.equals("goals");
        for (Item item : items) {
            if (allowed.stream().noneMatch(unit -> unit.get("code").equals(item.code()))) {
                throw new BonusProblem(403, "单位不存在或无权操作");
            }
            check(seen.add(item.code()), "重复单位：" + item.code());
            check(!goal || item.amount().signum() > 0, "目标不能为零");
            if (!goal) {
                check(!repository.rows("SELECT 1 FROM bn_goal WHERE period_key=? AND unit_code=?", period, item.code()).isEmpty(),
                        item.code() + " 未录入目标，请先录目标");
            }
            String previous = goal ? "SELECT goal_amt AS amt,0 AS flag FROM bn_goal WHERE period_key=? AND unit_code=?"
                    : "SELECT actual_amt AS amt,veto_flag AS flag FROM bn_fact WHERE period_key=? AND unit_code=?";
            var old = repository.rows(previous, period, item.code());
            if (old.isEmpty() || item.amount().compareTo((BigDecimal) old.get(0).get("amt")) != 0
                    || item.veto() != ((Number) old.get(0).get("flag")).intValue()) same = false;
        }
        check(!same, "重复提交：本期间数据没有变化");
        policy(period);
    }

    private Map<String, Object> policy(String period) {
        var list = repository.rows("SELECT * FROM bn_policy WHERE since_month<=? AND until_month>=? ORDER BY since_month DESC LIMIT 1",
                period, period);
        check(!list.isEmpty(), "该期间没有有效规则");
        return list.get(0);
    }

    @Transactional
    public Object goal(String token, Map<String, String> fields) {
        repository.lock();
        User user = access.auth(token, "BRANCH");
        String period = month(fields.get("period"));
        var items = List.of(new Item(fields.getOrDefault("code", user.unit()), number(fields.get("amount"), "目标"), 0));
        validate(user, "goals", period, items);
        return save(user, "goals", period, items);
    }

    @Transactional
    public Object upload(String token, String type, String period, boolean preview, MultipartFile file) {
        if (!preview) repository.lock();
        check(List.of("goals", "facts").contains(type), "导入类型错误");
        User user = access.auth(token, type.equals("goals") ? "BRANCH" : "CITY");
        var parsed = BonusExcel.parse(file, type, period, repository.units(user));
        validate(user, type, period, parsed.items());
        return preview ? parsed : save(user, type, period, parsed.items());
    }

    @Transactional
    public Object recalculate(String token, String period) {
        repository.lock();
        User user = access.auth(token, "ADMIN", "CITY");
        var items = data(user, "facts", period).stream().map(row -> new Item((String) row.get("unit_code"),
                (BigDecimal) row.get("actual_amt"), (int) row.get("veto_flag"))).toList();
        check(!items.isEmpty(), "暂无完成值");
        return save(user, "recalc", period, items);
    }

    private Object save(User user, String type, String period, List<Item> items) {
        String id = UUID.randomUUID().toString();
        var rule = policy(period);
        int count = 0;
        for (Item item : items) {
            if (type.equals("goals")) {
                db.update("DELETE FROM bn_goal WHERE period_key=? AND unit_code=?", period, item.code());
                db.update("INSERT INTO bn_goal VALUES(?,?,?,?)", period, item.code(), item.amount(), id);
            }
            if (type.equals("facts")) {
                db.update("DELETE FROM bn_fact WHERE period_key=? AND unit_code=?", period, item.code());
                db.update("INSERT INTO bn_fact VALUES(?,?,?,?,?)", period, item.code(), item.amount(), item.veto(), id);
            }
            var pairs = repository.rows("""
                    SELECT g.goal_amt,f.actual_amt,f.veto_flag FROM bn_goal g JOIN bn_fact f
                    ON g.period_key=f.period_key AND g.unit_code=f.unit_code WHERE g.period_key=? AND g.unit_code=?
                    """, period, item.code());
            if (pairs.isEmpty()) continue;
            calculate(period, item.code(), id, pairs.get(0), rule);
            count++;
        }
        if (type.equals("recalc")) db.update("DELETE FROM bn_legacy_pending WHERE period_key=?", period);
        repository.batch(id, period, type, user.login(), items.size());
        String suffix = count == 0 ? "，等待完成值" : "";
        return Map.of("batch", id, "message", "已处理 " + items.size() + " 条，测算 " + count + " 条" + suffix);
    }

    private void calculate(String period, String code, String id, Map<String, Object> row, Map<String, Object> rule) {
        BigDecimal goal = (BigDecimal) row.get("goal_amt");
        BigDecimal actual = (BigDecimal) row.get("actual_amt");
        BigDecimal scaled = actual.movePointRight(2);
        check(goal.signum() > 0, "目标为零不能测算");
        String tier = "low";
        if (scaled.compareTo(goal.multiply((BigDecimal) rule.get("high_pct"))) >= 0) tier = "high";
        else if (scaled.compareTo(goal.multiply((BigDecimal) rule.get("low_pct"))) >= 0) tier = "mid";
        BigDecimal factor = (BigDecimal) rule.get(tier + "_mult");
        BigDecimal raw = factor.multiply((BigDecimal) rule.get("base_amt"));
        BigDecimal pay = raw.max((BigDecimal) rule.get("min_amt")).min((BigDecimal) rule.get("max_amt"));
        String reason = switch (tier) { case "high" -> "高阶"; case "mid" -> "中阶"; default -> "低阶"; };
        if (pay.compareTo(raw) > 0) reason = "保底";
        if (pay.compareTo(raw) < 0) reason = "封顶";
        if ((int) row.get("veto_flag") == 1 && (int) rule.get("veto_on") == 1) {
            pay = BigDecimal.ZERO;
            reason = "否决";
        }
        db.update("DELETE FROM bn_result WHERE period_key=? AND unit_code=?", period, code);
        db.update("INSERT INTO bn_result VALUES(?,?,?,?,?,?,?,?,?,?,?)", period, code, goal, actual,
                row.get("veto_flag"), scaled.divide(goal, 4, RoundingMode.HALF_UP), factor,
                pay.setScale(2, RoundingMode.HALF_UP), rule.get("ver"), reason, id);
    }

    @Transactional(readOnly = true)
    public byte[] excel(String token, String type, String period) throws java.io.IOException {
        User user = access.auth(token);
        check(List.of("goals", "facts", "results").contains(type), "未知表格");
        if (type.equals("results") && pending(period)) throw new BonusProblem(409, "规则已更新，请先进行当期重算");
        return BonusExcel.write(type, period, type.equals("results") ? data(user, type, period) : repository.units(user));
    }
}
