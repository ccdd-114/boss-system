-- 总经理经营调度台 boss_system 初始化（幂等：仅新建表 + 种子数据）
CREATE TABLE IF NOT EXISTS boss_user (
    id BIGINT NOT NULL AUTO_INCREMENT,
    username VARCHAR(64) NOT NULL,
    password_hash VARCHAR(128) NOT NULL,
    nickname VARCHAR(64) NOT NULL,
    role VARCHAR(32) NOT NULL COMMENT 'BOSS/ADMIN',
    status TINYINT NOT NULL DEFAULT 0,
    last_login_at DATETIME NULL,
    created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    PRIMARY KEY (id),
    UNIQUE KEY uk_boss_user_username (username)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE IF NOT EXISTS boss_session (
    token VARCHAR(96) NOT NULL,
    user_id BIGINT NOT NULL,
    expires_at DATETIME NOT NULL,
    created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (token),
    KEY idx_boss_session_user (user_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE IF NOT EXISTS boss_config (
    config_key VARCHAR(64) NOT NULL,
    config_value LONGTEXT NULL,
    updated_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    PRIMARY KEY (config_key)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE IF NOT EXISTS boss_system_registry (
    system_code VARCHAR(32) NOT NULL,
    system_name VARCHAR(64) NOT NULL,
    short_name VARCHAR(32) NULL,
    description VARCHAR(255) NULL,
    enabled TINYINT NOT NULL DEFAULT 1,
    sort_order INT NOT NULL DEFAULT 0,
    color VARCHAR(32) NULL,
    icon VARCHAR(32) NULL,
    base_url VARCHAR(255) NULL,
    entry_path VARCHAR(255) NULL,
    health_status VARCHAR(32) NOT NULL DEFAULT 'UNKNOWN',
    health_message VARCHAR(255) NULL,
    last_sync_at DATETIME NULL,
    last_sync_result VARCHAR(32) NULL,
    last_sync_message VARCHAR(500) NULL,
    board_json LONGTEXT NULL,
    board_updated_at DATETIME NULL,
    updated_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    PRIMARY KEY (system_code)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE IF NOT EXISTS boss_axis_event (
    id BIGINT NOT NULL AUTO_INCREMENT,
    source_system VARCHAR(16) NOT NULL,
    event_id VARCHAR(128) NOT NULL,
    biz_key VARCHAR(128) NULL,
    biz_name VARCHAR(255) NULL,
    customer_name VARCHAR(255) NULL,
    owner_name VARCHAR(128) NULL,
    amount DECIMAL(18,2) NULL,
    lane VARCHAR(16) NOT NULL,
    entity_type VARCHAR(64) NULL,
    entity_id VARCHAR(64) NULL,
    entity_no VARCHAR(128) NULL,
    entity_name VARCHAR(255) NULL,
    event_type VARCHAR(64) NULL,
    phase VARCHAR(64) NULL,
    occurred_at DATETIME NULL,
    actor VARCHAR(128) NULL,
    title VARCHAR(255) NULL,
    summary TEXT NULL,
    status_before VARCHAR(64) NULL,
    status_after VARCHAR(64) NULL,
    severity VARCHAR(16) NULL,
    refs_json LONGTEXT NULL,
    source_url VARCHAR(500) NULL,
    synced_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (id),
    UNIQUE KEY uk_boss_axis_source_event (source_system, event_id),
    KEY idx_boss_axis_occurred (occurred_at),
    KEY idx_boss_axis_biz (biz_key),
    KEY idx_boss_axis_lane (lane)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE IF NOT EXISTS boss_approval (
    id BIGINT NOT NULL AUTO_INCREMENT,
    source_system VARCHAR(16) NOT NULL,
    approval_type VARCHAR(32) NOT NULL,
    source_id VARCHAR(128) NOT NULL,
    title VARCHAR(255) NULL,
    summary TEXT NULL,
    applicant_name VARCHAR(128) NULL,
    applicant_role VARCHAR(64) NULL,
    detail_json LONGTEXT NULL,
    status VARCHAR(32) NOT NULL DEFAULT 'PENDING',
    decision_comment VARCHAR(500) NULL,
    decided_by VARCHAR(64) NULL,
    decided_at DATETIME NULL,
    created_at DATETIME NULL,
    source_url VARCHAR(500) NULL,
    synced_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (id),
    UNIQUE KEY uk_boss_approval (source_system, approval_type, source_id),
    KEY idx_boss_approval_status (status)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE IF NOT EXISTS boss_announcement (
    id BIGINT NOT NULL AUTO_INCREMENT,
    origin_system VARCHAR(16) NOT NULL,
    origin_id VARCHAR(128) NOT NULL,
    title VARCHAR(255) NOT NULL,
    content LONGTEXT NULL,
    category VARCHAR(32) NULL,
    status VARCHAR(32) NOT NULL DEFAULT 'PUBLISHED',
    publisher_name VARCHAR(128) NULL,
    submitted_by_id BIGINT NULL,
    submitted_by_name VARCHAR(128) NULL,
    review_comment VARCHAR(500) NULL,
    published_at DATETIME NULL,
    offline_at DATETIME NULL,
    read_count INT NOT NULL DEFAULT 0,
    total_users INT NOT NULL DEFAULT 0,
    source_url VARCHAR(500) NULL,
    created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    PRIMARY KEY (id),
    UNIQUE KEY uk_boss_announcement (origin_system, origin_id),
    KEY idx_boss_announcement_status (status)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE IF NOT EXISTS boss_announcement_image (
    id BIGINT NOT NULL AUTO_INCREMENT,
    announcement_id BIGINT NOT NULL,
    file_name VARCHAR(255) NULL,
    content_type VARCHAR(128) NULL,
    stored_name VARCHAR(255) NOT NULL,
    file_size INT NULL,
    created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (id),
    KEY idx_boss_ann_image (announcement_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE IF NOT EXISTS boss_announcement_delivery (
    id BIGINT NOT NULL AUTO_INCREMENT,
    announcement_id BIGINT NOT NULL,
    target_system VARCHAR(16) NOT NULL,
    status VARCHAR(32) NOT NULL DEFAULT 'PENDING',
    remote_id VARCHAR(128) NULL,
    error_message VARCHAR(500) NULL,
    pushed_at DATETIME NULL,
    read_count INT NOT NULL DEFAULT 0,
    total_users INT NOT NULL DEFAULT 0,
    updated_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    PRIMARY KEY (id),
    UNIQUE KEY uk_boss_ann_delivery (announcement_id, target_system)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE IF NOT EXISTS boss_announcement_read (
    announcement_id BIGINT NOT NULL,
    user_id BIGINT NOT NULL,
    read_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (announcement_id, user_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE IF NOT EXISTS boss_feedback_thread (
    id BIGINT NOT NULL AUTO_INCREMENT,
    source_system VARCHAR(16) NOT NULL,
    source_thread_id VARCHAR(128) NOT NULL,
    title VARCHAR(255) NULL,
    target_name VARCHAR(128) NULL,
    target_user_id VARCHAR(128) NULL,
    project_no VARCHAR(128) NULL,
    project_name VARCHAR(255) NULL,
    status VARCHAR(32) NOT NULL DEFAULT 'OPEN',
    last_message_at DATETIME NULL,
    last_from_boss TINYINT NOT NULL DEFAULT 0,
    unread_for_boss TINYINT NOT NULL DEFAULT 1,
    created_at DATETIME NULL,
    synced_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (id),
    UNIQUE KEY uk_boss_feedback_thread (source_system, source_thread_id),
    KEY idx_boss_feedback_last (last_message_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE IF NOT EXISTS boss_feedback_message (
    id BIGINT NOT NULL AUTO_INCREMENT,
    thread_id BIGINT NOT NULL,
    source_message_id VARCHAR(128) NULL,
    author_name VARCHAR(128) NULL,
    author_role VARCHAR(64) NULL,
    from_boss TINYINT NOT NULL DEFAULT 0,
    content LONGTEXT NULL,
    created_at DATETIME NULL,
    synced_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (id),
    KEY idx_boss_feedback_msg_thread (thread_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE IF NOT EXISTS boss_dispatch (
    id BIGINT NOT NULL AUTO_INCREMENT,
    title VARCHAR(255) NOT NULL,
    content TEXT NULL,
    category VARCHAR(32) NULL,
    owner_name VARCHAR(128) NULL,
    due_date DATE NULL,
    priority VARCHAR(16) NOT NULL DEFAULT 'NORMAL',
    status VARCHAR(32) NOT NULL DEFAULT 'OPEN',
    created_by VARCHAR(64) NULL,
    created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    completed_at DATETIME NULL,
    PRIMARY KEY (id),
    KEY idx_boss_dispatch_status (status)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE IF NOT EXISTS boss_dispatch_log (
    id BIGINT NOT NULL AUTO_INCREMENT,
    dispatch_id BIGINT NOT NULL,
    action VARCHAR(32) NOT NULL,
    content TEXT NULL,
    operator_name VARCHAR(64) NULL,
    created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (id),
    KEY idx_boss_dispatch_log (dispatch_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE IF NOT EXISTS boss_audit_log (
    id BIGINT NOT NULL AUTO_INCREMENT,
    actor VARCHAR(64) NULL,
    action VARCHAR(64) NOT NULL,
    target_type VARCHAR(32) NULL,
    target_id VARCHAR(128) NULL,
    detail TEXT NULL,
    created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (id),
    KEY idx_boss_audit_created (created_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE IF NOT EXISTS boss_ai_conversation (
    id BIGINT NOT NULL AUTO_INCREMENT,
    user_id BIGINT NOT NULL,
    title VARCHAR(255) NULL,
    created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    PRIMARY KEY (id),
    KEY idx_boss_ai_conv_user (user_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE IF NOT EXISTS boss_ai_message (
    id BIGINT NOT NULL AUTO_INCREMENT,
    conversation_id BIGINT NOT NULL,
    role VARCHAR(16) NOT NULL,
    content LONGTEXT NULL,
    sources_json LONGTEXT NULL,
    created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (id),
    KEY idx_boss_ai_msg_conv (conversation_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

-- 系统注册表：3 个已接入 + 6 个预留口子
INSERT IGNORE INTO boss_system_registry (system_code, system_name, short_name, description, enabled, sort_order, color, icon, health_status) VALUES
('CRM', '销售管理系统', '销售', '客户、商机、合同、回款、踏勘与出差', 1, 10, '#2f6fed', 'sales', 'UNKNOWN'),
('TECH', '技术支持系统', '技术', '技术请求、工单、SLA 与技术支持协同', 1, 20, '#0e9f6e', 'tech', 'UNKNOWN'),
('EPC', '工程全周期系统', '工程', '项目立项、进度里程碑、成本与验收', 1, 30, '#d97706', 'epc', 'UNKNOWN'),
('FIN', '财务管理系统', '财务', '预留：财务核算、费用与发票', 0, 40, '#7c3aed', 'fin', 'UNKNOWN'),
('HR', '人力资源系统', '人力', '预留：组织人事、考勤与绩效', 0, 50, '#db2777', 'hr', 'UNKNOWN'),
('SCM', '采购供应链系统', '采购', '预留：供应商、采购与库存', 0, 60, '#0891b2', 'scm', 'UNKNOWN'),
('MES', '生产制造系统', '生产', '预留：排产、制造执行与质量', 0, 70, '#4f46e5', 'mes', 'UNKNOWN'),
('CS', '客户服务系统', '客服', '预留：售后工单与客户满意度', 0, 80, '#ea580c', 'cs', 'UNKNOWN'),
('OA', '办公协同系统', '办公', '预留：流程审批、公文与会务', 0, 90, '#64748b', 'oa', 'UNKNOWN');

INSERT IGNORE INTO boss_config (config_key, config_value) VALUES
('thresholds', '{"opportunityStallDays":14,"paymentOverdueDays":7,"milestoneLateDays":3,"costOverBudgetPct":5,"slaOverdueHours":24,"approvalPendingHours":24,"feedbackUnrepliedHours":24,"warningCount":0}');
