-- 《你持有一百年看看》schema v1 (17 tables)
-- 2026-10-25：价格类列 2 位小数 → 3 位（ETF 按 0.001 报价；股票仍按 2 位展示）
-- 2026-12-04：sys_user.username 不再唯一（存档重命名允许同名，spec 附录 A.6）
-- 2026-12-05：限价挂单（user_pending_order）与 sys_user.frozen_cash（挂买单冻结资金）

CREATE TABLE IF NOT EXISTS sys_user (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    username VARCHAR(50) NOT NULL,
    password VARCHAR(100) NOT NULL,
    balance DECIMAL(12,2) NOT NULL,
    debt DECIMAL(12,2) NOT NULL,
    shark_debt DECIMAL(12,2) NOT NULL DEFAULT 0.00,
    frozen_cash DECIMAL(12,2) NOT NULL DEFAULT 0.00,
    created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    INDEX idx_username (username)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE IF NOT EXISTS stock_info (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    stock_code VARCHAR(10) NOT NULL UNIQUE,
    stock_name VARCHAR(50) NOT NULL,
    sector VARCHAR(20) NOT NULL,
    base_price DECIMAL(10,3) NOT NULL,
    beta DOUBLE NOT NULL,
    index_weight DOUBLE NOT NULL
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE IF NOT EXISTS user_stock_state (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    user_id BIGINT NOT NULL,
    stock_id BIGINT NOT NULL,
    prev_close DECIMAL(10,3) NOT NULL,
    open_price DECIMAL(10,3) NULL,
    high_price DECIMAL(10,3) NULL,
    low_price DECIMAL(10,3) NULL,
    current_price DECIMAL(10,3) NOT NULL,
    limit_up_streak INT NOT NULL DEFAULT 0,
    halted TINYINT(1) NOT NULL DEFAULT 0,
    halt_until_day INT NULL,
    is_st TINYINT(1) NOT NULL DEFAULT 0,
    gap_pct DOUBLE NOT NULL DEFAULT 0,
    day_change_pct DOUBLE NULL,
    version INT NOT NULL DEFAULT 0,
    UNIQUE KEY uk_user_stock (user_id, stock_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE IF NOT EXISTS stock_daily_bar (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    user_id BIGINT NOT NULL,
    stock_id BIGINT NOT NULL,
    game_day INT NOT NULL,
    open DECIMAL(10,3) NOT NULL,
    high DECIMAL(10,3) NOT NULL,
    low DECIMAL(10,3) NOT NULL,
    close DECIMAL(10,3) NOT NULL,
    change_pct DOUBLE NULL,
    UNIQUE KEY uk_user_stock_day (user_id, stock_id, game_day),
    INDEX idx_user_stock (user_id, stock_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE IF NOT EXISTS user_position (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    user_id BIGINT NOT NULL,
    stock_id BIGINT NOT NULL,
    shares INT NOT NULL DEFAULT 0,
    available_shares INT NOT NULL DEFAULT 0,
    avg_cost DECIMAL(10,3) NOT NULL DEFAULT 0,
    UNIQUE KEY uk_user_stock (user_id, stock_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE IF NOT EXISTS trade_record (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    user_id BIGINT NOT NULL,
    stock_id BIGINT NOT NULL,
    trade_type VARCHAR(8) NOT NULL,
    price DECIMAL(10,3) NOT NULL,
    shares INT NOT NULL,
    amount DECIMAL(12,2) NOT NULL,
    commission DECIMAL(12,2) NOT NULL,
    tax DECIMAL(12,2) NOT NULL,
    game_day INT NOT NULL,
    tick_index INT NOT NULL DEFAULT 0,
    created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    INDEX idx_user_day (user_id, game_day)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE IF NOT EXISTS loan_record (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    user_id BIGINT NOT NULL,
    loan_type VARCHAR(16) NOT NULL,
    amount DECIMAL(12,2) NOT NULL,
    debt_after DECIMAL(12,2) NOT NULL,
    game_day INT NOT NULL,
    created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    INDEX idx_user_day (user_id, game_day)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE IF NOT EXISTS game_event (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    user_id BIGINT NOT NULL,
    stock_id BIGINT NULL,
    scope VARCHAR(16) NOT NULL,
    script_type VARCHAR(32) NOT NULL,
    event_type VARCHAR(16) NOT NULL,
    impact_pattern VARCHAR(32) NULL,
    title VARCHAR(128) NOT NULL,
    content TEXT NULL,
    impact_pct DOUBLE NULL,
    game_day INT NOT NULL,
    created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    INDEX idx_user_day (user_id, game_day)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE IF NOT EXISTS user_message (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    user_id BIGINT NOT NULL,
    source VARCHAR(16) NOT NULL,
    truth_status VARCHAR(16) NULL,
    type VARCHAR(16) NOT NULL,
    title VARCHAR(128) NOT NULL,
    content TEXT NULL,
    stock_id BIGINT NULL,
    sector VARCHAR(16) NULL,
    followup_of BIGINT NULL,
    is_read TINYINT(1) NOT NULL DEFAULT 0,
    game_day INT NOT NULL,
    created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    INDEX idx_user_day (user_id, game_day)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE IF NOT EXISTS user_game_state (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    user_id BIGINT NOT NULL UNIQUE,
    current_day INT NOT NULL DEFAULT 1,
    market_state VARCHAR(32) NOT NULL,
    tick_index INT NOT NULL DEFAULT 0,
    world_seed BIGINT NOT NULL,
    game_mode VARCHAR(16) NOT NULL DEFAULT 'STANDARD',
    index_value DOUBLE NOT NULL DEFAULT 1000,
    prev_index DOUBLE NOT NULL DEFAULT 1000,
    prev_total_asset DECIMAL(12,2) NULL,
    vol_regime VARCHAR(16) NOT NULL DEFAULT 'NORMAL',
    tier VARCHAR(16) NOT NULL DEFAULT 'RETAIL',
    end_reason VARCHAR(32) NULL,
    end_day INT NULL,
    updated_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE IF NOT EXISTS user_title (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    user_id BIGINT NOT NULL,
    title_code VARCHAR(64) NOT NULL,
    title_name VARCHAR(64) NOT NULL,
    kind VARCHAR(16) NOT NULL,
    game_day INT NOT NULL,
    created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    UNIQUE KEY uk_user_title (user_id, title_code)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE IF NOT EXISTS user_era (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    user_id BIGINT NOT NULL,
    era_index INT NOT NULL,
    era_code VARCHAR(32) NOT NULL,
    start_day INT NOT NULL,
    end_day INT NOT NULL,
    params_json TEXT NULL,
    UNIQUE KEY uk_user_era (user_id, era_index)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE IF NOT EXISTS user_script_day (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    user_id BIGINT NOT NULL,
    game_day INT NOT NULL,
    script_type VARCHAR(32) NOT NULL,
    params_json TEXT NULL,
    UNIQUE KEY uk_user_script (user_id, game_day, script_type)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE IF NOT EXISTS user_daily_snapshot (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    user_id BIGINT NOT NULL,
    game_day INT NOT NULL,
    cash DECIMAL(12,2) NOT NULL,
    market_value DECIMAL(12,2) NOT NULL,
    debt DECIMAL(12,2) NOT NULL,
    shark_debt DECIMAL(12,2) NOT NULL DEFAULT 0.00,
    net_asset DECIMAL(12,2) NOT NULL,
    day_return_pct DOUBLE NULL,
    index_value DOUBLE NOT NULL,
    index_day_pct DOUBLE NULL,
    npc_assets_json TEXT NULL,
    UNIQUE KEY uk_user_day (user_id, game_day)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE IF NOT EXISTS user_ipo_record (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    user_id BIGINT NOT NULL,
    script_day_id BIGINT NOT NULL,
    ipo_name VARCHAR(64) NOT NULL,
    issue_price DECIMAL(10,3) NOT NULL,
    status VARCHAR(16) NOT NULL,
    profit DECIMAL(12,2) NULL,
    game_day INT NOT NULL,
    created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    INDEX idx_user_day (user_id, game_day)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

-- 高利贷台账：一笔一行，各自带起算日与到期日（还款按到期日近的优先冲销）。
-- 日息不存列：按账龄 (game_day - start_day) 从 GameConstants 的递增表推导，避免与规则漂移。
-- status：OPEN 在借 / OVERDUE 逾期未清（利滚利继续计息、每天催债）/ REPAID 已结清。
CREATE TABLE IF NOT EXISTS user_shark_loan (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    user_id BIGINT NOT NULL,
    principal DECIMAL(12,2) NOT NULL,
    balance DECIMAL(12,2) NOT NULL,
    start_day INT NOT NULL,
    due_day INT NOT NULL,
    status VARCHAR(16) NOT NULL,
    created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    INDEX idx_user_status (user_id, status)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

-- 限价挂单（2026-12-05，spec 附录 A.1 纪元 3「流动性枯竭」与纪元 5「熔断日挂单作废」的落点）：
-- 当日有效——收盘未成交即 EXPIRED，熔断提前收工即 VOIDED，两者都会退回冻结的资金/可卖股数。
--
-- 冻结口径（刻意不扣 balance）：
--   买单冻结 sys_user.frozen_cash = limit_price × shares + 预估佣金；balance 仍是"总现金"，
--   净资产 = balance + 市值 − 负债 才不会因为挂单而缩水。可用现金 = balance − frozen_cash。
--   卖单冻结 user_position.available_shares（shares 不动，市值口径不受影响）。
--
-- status：PENDING 挂单中 / FILLED 完全成交 / CANCELLED 玩家撤单 /
--         EXPIRED 收盘未成交自动作废 / VOIDED 熔断提前收工作废。
-- filled_shares 支持部分成交（纪元 3 跌停封死时每跳只成交委托量的两成）。
CREATE TABLE IF NOT EXISTS user_pending_order (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    user_id BIGINT NOT NULL,
    stock_id BIGINT NOT NULL,
    side VARCHAR(8) NOT NULL,
    limit_price DECIMAL(10,3) NOT NULL,
    shares INT NOT NULL,
    filled_shares INT NOT NULL DEFAULT 0,
    status VARCHAR(16) NOT NULL,
    game_day INT NOT NULL,
    created_tick INT NOT NULL DEFAULT 0,
    created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    INDEX idx_user_status (user_id, status),
    INDEX idx_user_day (user_id, game_day)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
