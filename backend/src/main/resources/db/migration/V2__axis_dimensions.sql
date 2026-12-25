-- 业务全轴维度补齐：客户键、业务类型、负责人部门，用于业务时间轴的四维筛选。
ALTER TABLE boss_axis_event
    ADD COLUMN customer_key VARCHAR(255) NULL COMMENT '客户筛选键（客户名称）' AFTER customer_name,
    ADD COLUMN owner_dept VARCHAR(32) NULL COMMENT '负责人部门：SALES/TECH/EPC' AFTER owner_name,
    ADD COLUMN biz_type VARCHAR(64) NULL COMMENT '业务/项目类型' AFTER owner_dept,
    ADD KEY idx_boss_axis_customer_key (customer_key),
    ADD KEY idx_boss_axis_owner (owner_dept, owner_name),
    ADD KEY idx_boss_axis_biz_type (biz_type);
