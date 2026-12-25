package app.bonus;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
class BonusRepository {
    private final JdbcTemplate db;

    BonusRepository(JdbcTemplate db) {
        this.db = db;
    }

    // 所有写操作先锁定同一行，再读取权限、当期数据和规则，避免导入与规则调整交错。
    void lock() {
        db.queryForList("SELECT id FROM bn_write_lock WHERE id=1 FOR UPDATE");
    }

    List<Map<String, Object>> rows(String sql, Object... args) {
        return db.query(sql, (rs, i) -> {
            Map<String, Object> result = new LinkedHashMap<>();
            var metadata = rs.getMetaData();
            for (int column = 1; column <= metadata.getColumnCount(); column++) {
                result.put(metadata.getColumnLabel(column).toLowerCase(Locale.ROOT), rs.getObject(column));
            }
            return result;
        }, args);
    }

    List<Map<String, Object>> units(BonusAccess.User user) {
        if (user.branch()) return rows("SELECT * FROM bn_unit WHERE code=?", user.unit());
        return rows("SELECT * FROM bn_unit ORDER BY code");
    }

    void log(String actor, String event, String detail) {
        db.update("INSERT INTO bn_audit(actor,event_name,detail) VALUES(?,?,?)", actor, event, detail);
    }

    void batch(String id, String period, String action, String actor, int count) {
        db.update("INSERT INTO bn_batch(batch_id,period_key,action_type,actor,item_count) VALUES(?,?,?,?,?)",
                id, period, action, actor, count);
        log(actor, action, period + " · " + count + " 条 · " + id);
    }
}
