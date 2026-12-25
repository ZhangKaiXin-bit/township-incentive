package app.bonus;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.time.Instant;
import java.time.YearMonth;
import java.util.Arrays;
import java.util.Base64;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.PBEKeySpec;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import static app.bonus.BonusProblem.check;

@Service
class BonusAccess implements ApplicationRunner {
    record User(String login, String kind, String unit) {
        boolean branch() { return kind.equals("BRANCH"); }
    }

    private record Ticket(String login, Instant expiry) {}

    private final Map<String, Ticket> sessions = new ConcurrentHashMap<>();
    private final JdbcTemplate db;
    private final BonusRepository repository;

    BonusAccess(JdbcTemplate db, BonusRepository repository) {
        this.db = db;
        this.repository = repository;
    }

    @Override
    @Transactional
    public void run(ApplicationArguments args) {
        repository.lock();
        User[] demo = {new User("admin", "ADMIN", null), new User("city", "CITY", null),
                new User("north", "BRANCH", "A01"), new User("south", "BRANCH", "A02"),
                new User("hill", "BRANCH", "A03")};
        for (User user : demo) {
            if (repository.rows("SELECT 1 FROM bn_account WHERE login=?", user.login()).isEmpty()) {
                db.update("INSERT INTO bn_account VALUES(?,?,?,?,1)", user.login(),
                        hash("Demo@2026", UUID.randomUUID().toString()), user.kind(), user.unit());
            }
        }
    }

    private static String hash(String password, String salt) {
        try {
            var spec = new PBEKeySpec(password.toCharArray(), salt.getBytes(StandardCharsets.UTF_8), 120000, 256);
            byte[] encoded = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).getEncoded();
            return salt + ":" + Base64.getEncoder().encodeToString(encoded);
        } catch (GeneralSecurityException ex) {
            throw new IllegalStateException(ex);
        }
    }

    User auth(String token, String... roles) {
        Ticket ticket = sessions.get(token);
        if (ticket == null || !ticket.expiry().isAfter(Instant.now())) throw new BonusProblem(401, "请重新登录");
        var rows = repository.rows("SELECT kind,unit_code FROM bn_account WHERE login=? AND enabled=1", ticket.login());
        if (rows.isEmpty()) throw new BonusProblem(401, "账号已停用");
        var row = rows.get(0);
        User user = new User(ticket.login(), (String) row.get("kind"), (String) row.get("unit_code"));
        if (roles.length > 0 && !Arrays.asList(roles).contains(user.kind())) {
            throw new BonusProblem(403, "当前角色没有此权限");
        }
        return user;
    }

    @Transactional
    public Object login(Map<String, String> body) {
        repository.lock();
        var rows = repository.rows("SELECT login,digest FROM bn_account WHERE login=? AND enabled=1", body.get("login"));
        if (!rows.isEmpty()) {
            var account = rows.get(0);
            String digest = (String) account.get("digest");
            if (digest.equals(hash(Objects.toString(body.get("password"), ""), digest.split(":")[0]))) {
                String name = (String) account.get("login");
                String token = UUID.randomUUID().toString();
                sessions.values().removeIf(ticket -> !ticket.expiry().isAfter(Instant.now()));
                sessions.put(token, new Ticket(name, Instant.now().plusSeconds(28800)));
                repository.log(name, "登录", "成功");
                return Map.of("token", token, "user", auth(token), "period", YearMonth.now().toString());
            }
        }
        throw new BonusProblem(401, "账号、密码错误或账号停用");
    }

    void logout(String token) {
        sessions.remove(token);
    }

    @Transactional
    public void account(String token, Map<String, String> values) {
        repository.lock();
        User admin = auth(token, "ADMIN");
        String login = Objects.toString(values.get("login"), "");
        String kind = values.get("kind");
        check(login.matches("[a-z0-9_]{2,32}") && Arrays.asList("BRANCH", "ADMIN", "CITY").contains(kind),
                "请检查账号和角色");
        int enabled = "1".equals(values.get("enabled")) ? 1 : 0;
        check(!login.equals(admin.login()) || (enabled == 1 && kind.equals("ADMIN")), "不可停用自己或移除自己的管理权限");
        String unit = kind.equals("BRANCH") ? values.get("unit_code") : null;
        if (kind.equals("BRANCH")) {
            check(repository.units(admin).stream().anyMatch(row -> row.get("code").equals(unit)), "请选择所属分公司");
        }
        String password = Objects.toString(values.get("password"), "");
        var old = repository.rows("SELECT digest FROM bn_account WHERE login=?", login);
        check((!old.isEmpty() && password.isEmpty()) || (password.length() >= 8 && password.length() <= 128),
                "新密码需要 8–128 位");
        String digest = password.isEmpty() ? (String) old.get(0).get("digest")
                : hash(password, UUID.randomUUID().toString());
        if (old.isEmpty()) db.update("INSERT INTO bn_account VALUES(?,?,?,?,?)", login, digest, kind, unit, enabled);
        else db.update("UPDATE bn_account SET digest=?,kind=?,unit_code=?,enabled=? WHERE login=?",
                digest, kind, unit, enabled, login);
        sessions.values().removeIf(ticket -> ticket.login().equals(login));
        repository.log(admin.login(), "权限维护", login + " " + kind + " " + unit + " 启用=" + enabled);
    }
}
