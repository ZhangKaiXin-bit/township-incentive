package app.bonus;

import java.time.YearMonth;

/** 参数错误与业务限制，可直接反馈给填报人员。 */
class BonusProblem extends RuntimeException {
    final int status;

    BonusProblem(int status, String message) {
        super(message);
        this.status = status;
    }

    static void check(boolean condition, String message) {
        if (!condition) throw new BonusProblem(400, message);
    }

    static String month(String value) {
        if (value == null || value.isBlank()) return YearMonth.now().toString();
        check(value.matches("[1-9]\\d{3}-(0[1-9]|1[012])"), "期间应为 YYYY-MM");
        return value;
    }
}
