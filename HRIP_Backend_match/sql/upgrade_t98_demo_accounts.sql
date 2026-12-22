-- upgrade_t98_demo_accounts.sql — 桌面演示账号（虚构数据，不含任何真实患者信息）。
--
-- 为什么需要：医疗登录走「sys_user 认证 → medical_user_profile 取医疗身份 →
-- 角色 key 与 medical_role 必须一致」。空库种子只有 admin/ry 两个 sys_user，
-- medical_user_profile 与 info 都是 0 行，登录必然 403「该账号未绑定医疗身份」。
--
-- 密码统一为 admin123（BCrypt，与 sys_user.admin 同一哈希），仅供演示环境使用。
-- 本脚本幂等：用 REPLACE / ON DUPLICATE KEY 保证可重复执行。
--
-- ── 与身份基线的关系（docs/medical-identity-baseline.md:26）──────────────────
-- 基线规定 info / users 是「只读迁移源，不再写入为新账号」。本脚本是这条规则的
-- **唯一豁免**，因为桌面演示库的 info 由 t0_legacy_schema.sql 建表、0 行数据，
-- 不放演示档案就没有 info_id 可绑，依赖链（t98 之后的每一步）全部走不通。
-- 豁免靠三条硬约束限定在演示库内，生产库执行会直接报错中止：
--   1) 守卫：info 里只要存在 id < 9000 的行（迁移数据），脚本立刻失败；
--   2) 演示档案一律落在保留段 9001–9003，与迁移数据的自增区间（当前 785 起）不相交；
--   3) 只 upsert 演示 id，绝不覆盖既有行的姓名/邮箱/密码。
--
-- 依赖：必须先执行 upgrade_t99_schema_drift.sql（补齐 sys_user.adress / audit），
-- 再执行本脚本，否则 INSERT 会报 Unknown column。
-- 顺序由 packaging/desktop/scripts/init-db.sh:111-114 保证。

SET NAMES utf8mb4;

-- ---------- 0. 守卫：只允许在演示空库执行 ----------
SET @migrated_info := (SELECT COUNT(*) FROM info WHERE id < 9000);
SET @guard := IF(@migrated_info = 0,
    'DO 0',
    'SELECT * FROM `_t98_ABORT_info 表已有迁移数据，本脚本只允许在演示空库执行`');
PREPARE g FROM @guard; EXECUTE g; DEALLOCATE PREPARE g;

-- ---------- 1. 医生与患者账号（虚构） ----------
INSERT INTO sys_user
    (user_id, dept_id, user_name, nick_name, user_type, email, phonenumber, sex, avatar,
     adress, password, status, del_flag, audit, create_by, create_time, remark)
VALUES
    (100, 103, 'doctor01', '李医生', '00', 'doctor01@example.com', '13800000001', '0', '',
     '演示地址-医生', '$2a$10$7JB720yubVSZvUI0rEqK/.VqGOZTH.ulu33dHOiBE8ByOhJIrdAu2', '0', '0', 0, 'admin', sysdate(), '演示账号-医生'),
    (101, 103, 'patient01', '张小明', '00', 'patient01@example.com', '13800000002', '0', '',
     '演示地址-患者', '$2a$10$7JB720yubVSZvUI0rEqK/.VqGOZTH.ulu33dHOiBE8ByOhJIrdAu2', '0', '0', 0, 'admin', sysdate(), '演示账号-患者')
ON DUPLICATE KEY UPDATE
    user_name = VALUES(user_name), nick_name = VALUES(nick_name), password = VALUES(password),
    status = '0', del_flag = '0', adress = VALUES(adress);

-- ---------- 2. 角色绑定：100=患者 101=医生 ----------
DELETE FROM sys_user_role WHERE user_id IN (100, 101);
INSERT INTO sys_user_role (user_id, role_id) VALUES (100, 101), (101, 100);

-- ---------- 3. 医疗档案表 info（保留 id 段，见文件头豁免条款） ----------
-- 用保留 id 而不是 1/2/3：迁移库的自增从 785 起，9001+ 永远不会与真实用户撞号。
INSERT INTO info (id, name, gender, age, user_type, password, email, avatar)
VALUES
    (9001, 'admin',     '男', 30, 3, '$2a$10$7JB720yubVSZvUI0rEqK/.VqGOZTH.ulu33dHOiBE8ByOhJIrdAu2', 'admin@example.com',     ''),
    (9002, 'doctor01',  '男', 38, 2, '$2a$10$7JB720yubVSZvUI0rEqK/.VqGOZTH.ulu33dHOiBE8ByOhJIrdAu2', 'doctor01@example.com',  ''),
    (9003, 'patient01', '男', 29, 1, '$2a$10$7JB720yubVSZvUI0rEqK/.VqGOZTH.ulu33dHOiBE8ByOhJIrdAu2', 'patient01@example.com', '')
ON DUPLICATE KEY UPDATE
    name = VALUES(name), user_type = VALUES(user_type), password = VALUES(password),
    email = VALUES(email);

-- ---------- 4. 医疗身份档案（sys_user ↔ info ↔ 医疗角色） ----------
-- info_id 必须非空：MedicalActorResolverImpl 把 info_id 为空视为「档案不完整」并 403。
-- doctor 还要求 chain_user_id 非空（链上身份绑定），这要等合约部署后走注册流程补齐；
-- 在此之前 doctor 登录会得到 403「医疗身份未完成链上绑定」，这是预期行为，不是缺陷。
REPLACE INTO medical_user_profile
    (sys_user_id, info_id, medical_role, real_name, status, create_time, update_time)
VALUES
    (1,   9001, 'admin',   '系统管理员', '0', sysdate(), sysdate()),
    (100, 9002, 'doctor',  '李医生',     '0', sysdate(), sysdate()),
    (101, 9003, 'patient', '张小明',     '0', sysdate(), sysdate());

-- ---------- 5. 校验 ----------
SELECT 'sys_user', COUNT(*) FROM sys_user
UNION ALL SELECT 'info', COUNT(*) FROM info
UNION ALL SELECT 'medical_user_profile', COUNT(*) FROM medical_user_profile
UNION ALL SELECT 'sys_user_role', COUNT(*) FROM sys_user_role;

-- 三个医疗身份必须各就各位，否则后面的演示剧本第一步就会 403。
SELECT p.sys_user_id, u.user_name, p.medical_role, p.info_id, i.name
FROM medical_user_profile p
JOIN sys_user u ON u.user_id = p.sys_user_id
LEFT JOIN info i ON i.id = p.info_id
WHERE p.sys_user_id IN (1, 100, 101)
ORDER BY p.sys_user_id;
