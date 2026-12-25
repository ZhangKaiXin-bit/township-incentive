SET NAMES utf8mb4;
CREATE DATABASE IF NOT EXISTS township_incentive CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci;
USE township_incentive;
CREATE TABLE IF NOT EXISTS bn_unit (code VARCHAR(20) PRIMARY KEY, title VARCHAR(80) NOT NULL UNIQUE);
CREATE TABLE IF NOT EXISTS bn_account (login VARCHAR(40) PRIMARY KEY, digest VARCHAR(180) NOT NULL, kind VARCHAR(12) NOT NULL, unit_code VARCHAR(20), enabled INT NOT NULL);
CREATE TABLE IF NOT EXISTS bn_policy (ver INT PRIMARY KEY, since_month VARCHAR(7) UNIQUE NOT NULL, until_month VARCHAR(7) NOT NULL, base_amt DECIMAL(16,2) NOT NULL, low_pct DECIMAL(8,2) NOT NULL, high_pct DECIMAL(8,2) NOT NULL, low_mult DECIMAL(8,2) NOT NULL, mid_mult DECIMAL(8,2) NOT NULL, high_mult DECIMAL(8,2) NOT NULL, min_amt DECIMAL(16,2) NOT NULL, max_amt DECIMAL(16,2) NOT NULL, veto_on INT NOT NULL);
CREATE TABLE IF NOT EXISTS bn_batch (batch_id VARCHAR(36) PRIMARY KEY, period_key VARCHAR(7) NOT NULL, action_type VARCHAR(24) NOT NULL, actor VARCHAR(40) NOT NULL, item_count INT NOT NULL, created_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP);
CREATE TABLE IF NOT EXISTS bn_goal (period_key VARCHAR(7), unit_code VARCHAR(20), goal_amt DECIMAL(16,2) NOT NULL, batch_id VARCHAR(36) NOT NULL, PRIMARY KEY(period_key,unit_code));
CREATE TABLE IF NOT EXISTS bn_fact (period_key VARCHAR(7), unit_code VARCHAR(20), actual_amt DECIMAL(16,2) NOT NULL, veto_flag INT NOT NULL, batch_id VARCHAR(36) NOT NULL, PRIMARY KEY(period_key,unit_code));
CREATE TABLE IF NOT EXISTS bn_result (period_key VARCHAR(7), unit_code VARCHAR(20), goal_amt DECIMAL(16,2), actual_amt DECIMAL(16,2), veto_flag INT, rate_pct DECIMAL(23,4), factor DECIMAL(8,2), payout DECIMAL(16,2), ver INT, reason VARCHAR(50), batch_id VARCHAR(36), PRIMARY KEY(period_key,unit_code));
CREATE TABLE IF NOT EXISTS bn_audit (id BIGINT AUTO_INCREMENT PRIMARY KEY, actor VARCHAR(40), event_name VARCHAR(50), detail VARCHAR(2000), created_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP);
INSERT INTO bn_unit SELECT 'A01','江北分公司' WHERE NOT EXISTS (SELECT 1 FROM bn_unit WHERE code='A01');
INSERT INTO bn_unit SELECT 'A02','南湖分公司' WHERE NOT EXISTS (SELECT 1 FROM bn_unit WHERE code='A02');
INSERT INTO bn_unit SELECT 'A03','青山分公司' WHERE NOT EXISTS (SELECT 1 FROM bn_unit WHERE code='A03');
INSERT INTO bn_policy SELECT 1,'2000-01','9999-12',3000,80,100,0.5,1,1.3,1200,4800,1 WHERE NOT EXISTS (SELECT 1 FROM bn_policy WHERE ver=1);

CREATE TABLE IF NOT EXISTS bn_write_lock (id INT PRIMARY KEY);
INSERT INTO bn_write_lock SELECT 1 WHERE NOT EXISTS (SELECT 1 FROM bn_write_lock WHERE id=1);
CREATE TABLE IF NOT EXISTS bn_legacy_pending (period_key VARCHAR(7) PRIMARY KEY);

CREATE TABLE IF NOT EXISTS bn_perf_rule (
    ver INT PRIMARY KEY, since_month VARCHAR(7) NOT NULL, until_month VARCHAR(7) NOT NULL,
    settings TEXT NOT NULL, actor VARCHAR(40) NOT NULL, created_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP
);
CREATE TABLE IF NOT EXISTS bn_perf_goal (
    period_key VARCHAR(7) NOT NULL, unit_code VARCHAR(20) NOT NULL, town VARCHAR(80) NOT NULL,
    manager VARCHAR(80) NOT NULL, targets TEXT NOT NULL, branch_score DECIMAL(4,2), batch_id VARCHAR(36) NOT NULL,
    PRIMARY KEY (period_key, unit_code, town)
);
CREATE TABLE IF NOT EXISTS bn_perf_fact (
    period_key VARCHAR(7) NOT NULL, unit_code VARCHAR(20) NOT NULL, town VARCHAR(80) NOT NULL,
    v_rate DECIMAL(9,6) NOT NULL, veto_flag INT NOT NULL, batch_id VARCHAR(36) NOT NULL,
    PRIMARY KEY (period_key, unit_code, town)
);
CREATE TABLE IF NOT EXISTS bn_perf_worker (
    period_key VARCHAR(7) NOT NULL, unit_code VARCHAR(20) NOT NULL, town VARCHAR(80) NOT NULL,
    employee_id VARCHAR(64) NOT NULL, kind VARCHAR(12) NOT NULL, volumes TEXT NOT NULL,
    PRIMARY KEY (period_key, employee_id)
);
CREATE TABLE IF NOT EXISTS bn_perf_result (
    period_key VARCHAR(7) NOT NULL, unit_code VARCHAR(20) NOT NULL, town VARCHAR(80) NOT NULL,
    ver INT NOT NULL, uniform_score DECIMAL(5,2) NOT NULL, branch_score DECIMAL(4,2),
    total_score DECIMAL(5,2), payout DECIMAL(16,2), breakdown LONGTEXT NOT NULL, batch_id VARCHAR(36) NOT NULL,
    PRIMARY KEY (period_key, unit_code, town)
);
