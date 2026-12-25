package app.bonus;

import java.io.IOException;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;

import app.bonus.BonusAccess.User;
import static app.bonus.BonusProblem.*;
import static app.bonus.Performance.*;

@Service
class PerformanceService implements ApplicationRunner {
    private final BonusAccess access;
    private final BonusRepository common;
    private final PerformanceRepository store;

    PerformanceService(BonusAccess access, BonusRepository common, PerformanceRepository store) {
        this.access = access;
        this.common = common;
        this.store = store;
    }

    @Override
    @Transactional
    public void run(ApplicationArguments args) {
        common.lock();
        if (store.rules().isEmpty()) {
            store.addRule(new Rule(1, "1000-01", "9999-12", Scoring.defaults()), "system");
        }
    }

    List<Rule> rules(String token) {
        access.auth(token);
        return store.rules();
    }

    // 同一首月的编辑始终产生新版本。先按首月去除被替代的版本，再应用生效区间。
    static Rule activeRule(List<Rule> newestFirst, String period) {
        Set<String> seen = new HashSet<>();
        Rule selected = null;
        for (Rule rule : newestFirst) {
            if (!seen.add(rule.since())) continue;
            if (rule.since().compareTo(period) > 0 || rule.until().compareTo(period) < 0) continue;
            if (selected == null || rule.since().compareTo(selected.since()) > 0) selected = rule;
        }
        check(selected != null, "本月没有生效的绩效规则");
        return selected;
    }

    @Transactional
    public Object saveRule(String token, Rule request) {
        common.lock();
        User admin = access.auth(token, "ADMIN");
        check(request.since() != null && !request.since().isBlank() && request.until() != null
                && !request.until().isBlank(), "请填写规则起止月份");
        String since = month(request.since());
        String until = month(request.until());
        check(since.compareTo(until) <= 0, "生效首月不能晚于截止月份");
        check(!since.equals("1000-01") || until.equals("9999-12"), "基础规则需要覆盖全部期间");
        var rules = store.rules();
        var last = rules.stream().filter(r -> r.since().equals(since)).findFirst();
        if (request.version() == 0) {
            check(last.isEmpty(), "该首月已有规则，请选择编辑");
        } else if (last.isEmpty() || request.version() != last.get().version()) {
            throw new BonusProblem(409, "规则已更新或生效首月已改变，请重新载入后编辑");
        }
        Settings settings = PerformanceInput.settings(request.settings());
        int version = rules.get(0).version() + 1;
        Rule rule = new Rule(version, since, until, settings);
        store.addRule(rule, admin.login());
        common.log(admin.login(), "绩效规则保存", "V" + version + " · " + since + " 至 " + until);
        return Map.of("version", version, "message", "已保存规则 V" + version + "，请重算受影响月份");
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Overview overview(String token, String period) {
        User user = access.auth(token);
        Rule rule = activeRule(store.rules(), period);
        return overview(user, period, rule);
    }

    private Overview overview(User user, String period, Rule rule) {
        var entries = List.copyOf(store.entries(user, period, rule).values());
        boolean pending = entries.stream().anyMatch(row -> row.result() == null || row.result().payout() == null);
        BigDecimal amount = pending ? null : entries.stream().map(row -> row.result().payout())
                .reduce(BigDecimal.ZERO, BigDecimal::add);
        return new Overview(period, rule, entries, METRICS, VOLUMES, KINDS, pending, amount);
    }

    @Transactional
    public Object submitGoal(String token, String period, Goal goal) {
        common.lock();
        User user = access.auth(token, "BRANCH");
        return goals(user, period, List.of(goal), false, Map.of());
    }

    @Transactional
    public Object submitScore(String token, String period, String unit, String town, BigDecimal score) {
        common.lock();
        User user = access.auth(token, "BRANCH");
        authorize(user, unit);
        Rule rule = activeRule(store.rules(), period);
        var entry = store.entries(user, period, rule).get(new Key(unit, PerformanceInput.text(town, "乡镇", 80)));
        check(entry != null, "请先上报本乡镇目标");
        Goal old = entry.goal();
        Goal goal = new Goal(unit, old.town(), old.manager(), old.targets(), PerformanceInput.branchScore(score));
        check(!goal.equals(old), "重复提交：分公司分没有变化");
        String batch = UUID.randomUUID().toString();
        saveGoal(period, rule, goal, entry, batch);
        return finish(user, batch, period, "perf_score", 1);
    }

    @Transactional
    public Object submitFacts(String token, String period, Facts facts) {
        common.lock();
        User user = access.auth(token, "CITY");
        return facts(user, period, List.of(facts), false, Map.of());
    }

    @Transactional
    public Object upload(String token, String period, String type, boolean preview, MultipartFile file) {
        check(type.equals("goals") || type.equals("facts"), "导入类型错误");
        if (!preview) common.lock();
        User user = access.auth(token, type.equals("goals") ? "BRANCH" : "CITY");
        var units = common.units(user);
        if (type.equals("goals")) {
            var parsed = PerformanceExcel.goals(file, period, units);
            return goals(user, period, parsed.items(), preview, parsed.mapping());
        }
        var parsed = PerformanceExcel.facts(file, period, units);
        return facts(user, period, parsed.items(), preview, parsed.mapping());
    }

    private void authorize(User user, String unit) {
        if (!Objects.equals(user.unit(), unit)) throw new BonusProblem(403, "仅可维护本分公司的目标和上报分");
    }

    private Object goals(User user, String period, List<Goal> input, boolean preview,
                         Map<String, String> mapping) {
        Rule rule = activeRule(store.rules(), period);
        var current = store.entries(user, period, rule);
        var names = new TreeSet<String>(String.CASE_INSENSITIVE_ORDER);
        var existing = new TreeSet<String>(String.CASE_INSENSITIVE_ORDER);
        current.keySet().forEach(key -> existing.add(key.town()));
        var normalized = new ArrayList<Goal>();
        boolean changed = false;
        for (Goal raw : input) {
            authorize(user, raw.unit());
            Goal goal = PerformanceInput.goal(raw);
            check(names.add(goal.town()), "重复乡镇：" + goal.town());
            Entry old = current.get(goal.key());
            if (old == null) {
                check(!existing.contains(goal.town()), "乡镇名称大小写不一致");
            } else if (goal.branchScore() == null) {
                goal = new Goal(goal.unit(), goal.town(), goal.manager(), goal.targets(), old.goal().branchScore());
            }
            if (old == null || !goal.equals(old.goal())) changed = true;
            normalized.add(goal);
        }
        check(changed, "重复提交：目标和上报分没有变化");
        if (preview) return Map.of("mapping", mapping, "items", normalized);
        String batch = UUID.randomUUID().toString();
        for (Goal goal : normalized) saveGoal(period, rule, goal, current.get(goal.key()), batch);
        return finish(user, batch, period, "perf_goals", normalized.size());
    }

    private void saveGoal(String period, Rule rule, Goal goal, Entry entry, String batch) {
        store.saveGoal(period, goal, batch);
        if (entry != null && entry.facts() != null) {
            store.saveResult(period, goal, Scoring.calculate(goal, entry.facts(), rule), batch);
        }
    }

    private Object facts(User user, String period, List<Facts> input, boolean preview, Map<String, String> mapping) {
        Rule rule = activeRule(store.rules(), period);
        Map<Key, Entry> current = store.entries(user, period, rule);
        var byTown = new LinkedHashMap<Key, Facts>();
        boolean changed = false;
        for (Facts raw : input) {
            Facts facts = PerformanceInput.facts(raw);
            var old = current.get(facts.key());
            check(old != null, facts.unit() + " · " + facts.town() + " 尚未报送目标");
            check(byTown.putIfAbsent(facts.key(), facts) == null, "重复乡镇：" + facts.town());
            if (!facts.equals(old.facts())) changed = true;
        }
        check(changed, "重复提交：完成值没有变化");
        // 覆盖粒度为乡镇。同一工号不能留在本次没有覆盖的其他乡镇。
        Set<String> ids = new TreeSet<>(String.CASE_INSENSITIVE_ORDER);
        for (var entry : current.values()) {
            Facts facts = byTown.getOrDefault(entry.goal().key(), entry.facts());
            if (facts == null) continue;
            for (Employee person : facts.employees()) {
                check(ids.add(person.id()), "当月办理工号重复：" + person.id() + "，请合并个人业务量并核对归属");
            }
        }
        var normalized = List.copyOf(byTown.values());
        if (preview) return Map.of("mapping", mapping, "items", normalized);
        String batch = UUID.randomUUID().toString();
        store.replaceFacts(period, normalized, batch);
        for (Facts facts : normalized) {
            Goal goal = current.get(facts.key()).goal();
            store.saveResult(period, goal, Scoring.calculate(goal, facts, rule), batch);
        }
        return finish(user, batch, period, "perf_facts", normalized.size());
    }

    @Transactional
    public Object recalculate(String token, String period) {
        common.lock();
        User user = access.auth(token, "ADMIN", "CITY");
        Rule rule = activeRule(store.rules(), period);
        String batch = UUID.randomUUID().toString();
        int count = 0;
        for (Entry entry : store.entries(user, period, rule).values()) {
            if (entry.facts() == null) continue;
            Result result = Scoring.calculate(entry.goal(), entry.facts(), rule);
            store.saveResult(period, entry.goal(), result, batch);
            count++;
        }
        check(count > 0, "当期暂无完成值");
        return finish(user, batch, period, "perf_recalc", count);
    }

    private Object finish(User user, String batch, String period, String action, int count) {
        common.batch(batch, period, action, user.login(), count);
        return Map.of("batch", batch, "message", "已处理 " + count + " 个乡镇，已按当期规则更新测算");
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public byte[] excel(String token, String period, String type) throws IOException {
        User user = access.auth(token);
        check(List.of("goals", "facts", "results").contains(type), "未知表格");
        var data = overview(user, period, activeRule(store.rules(), period));
        if (type.equals("results")) {
            check(!data.entries().isEmpty(), "暂无可导出的测算结果");
            if (data.pending()) throw new BonusProblem(409, "含待重算或资料不全的乡镇，请完成填报及当期重算后再导出");
            return PerformanceExcel.results(data);
        }
        return PerformanceExcel.sample(type, period, common.units(user), data.entries().stream().map(Entry::goal).toList());
    }
}
