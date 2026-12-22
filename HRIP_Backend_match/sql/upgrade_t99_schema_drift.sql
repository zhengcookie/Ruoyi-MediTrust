-- upgrade_t99_schema_drift.sql — 补齐「代码期望但 SQL 种子缺少」的列。
--
-- 背景：ruoyi-system 的 SysUserMapper.xml 明确 select `u.adress`（注意是 adress，
-- 该分支的历史拼写）与 `audit`，而仓库里的 ry_20231130.sql / meditrust-chain.sql /
-- 线上备份 dump 都没有这两列。结果是登录时
--   Unknown column 'u.adress' in 'field list'
-- 整条认证链直接 500。这里按「代码为准」把列补上，保证 schema 与 jar 一致。
--
-- MySQL 8 不支持 ADD COLUMN IF NOT EXISTS，用 information_schema 判断后动态执行，
-- 因此本脚本可重复执行。
--
-- 为什么是加列而不是改代码：发行包里的 ruoyi-admin.jar 已经按 `u.adress` 编译并运行，
-- 改 Mapper/实体再重打包属于另一个变更；这里的目标只是让「现有 jar + 现有种子」自洽。
-- 拼写是否该修、以及随之而来的前后端字段对齐，留给单独的重构任务（不要在本脚本里做）。

SET @db := DATABASE();

SET @c := (SELECT COUNT(*) FROM information_schema.columns
           WHERE table_schema = @db AND table_name = 'sys_user' AND column_name = 'adress');
SET @s := IF(@c = 0,
    'ALTER TABLE sys_user ADD COLUMN adress varchar(255) DEFAULT NULL COMMENT ''地址'' AFTER avatar',
    'DO 0');
PREPARE st FROM @s; EXECUTE st; DEALLOCATE PREPARE st;

SET @c := (SELECT COUNT(*) FROM information_schema.columns
           WHERE table_schema = @db AND table_name = 'sys_user' AND column_name = 'audit');
SET @s := IF(@c = 0,
    'ALTER TABLE sys_user ADD COLUMN audit int DEFAULT 0 COMMENT ''审核状态''',
    'DO 0');
PREPARE st FROM @s; EXECUTE st; DEALLOCATE PREPARE st;

SELECT 'sys_user.adress', COUNT(*) FROM information_schema.columns
WHERE table_schema = DATABASE() AND table_name = 'sys_user' AND column_name = 'adress'
UNION ALL
SELECT 'sys_user.audit', COUNT(*) FROM information_schema.columns
WHERE table_schema = DATABASE() AND table_name = 'sys_user' AND column_name = 'audit';
