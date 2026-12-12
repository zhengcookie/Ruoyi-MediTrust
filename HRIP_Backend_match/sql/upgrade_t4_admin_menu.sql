-- =============================================================================
-- MediTrust 升级 阶段 T4：管理台权限地基（issue #19 / T4）
-- 幂等脚本：可重复执行。MySQL 8.0。
--
-- 背景：
--   医疗管理员账号（info.user_type = 3）在登录时被授予 sys_role.role_key = 'admin'
--   这个 RuoYi 角色（见 MedicalIdentityServiceImpl.roleOfUserType）。
--   但 RuoYi 自带的 /system/user/**、/system/role/** 用
--   @PreAuthorize("@ss.hasPermi('system:user:list')") 这类菜单权限鉴权，
--   而权限集合来自 sys_role_menu。干净库只有 role_id = 2（common）的授权，
--   admin 角色一条都没有 —— 于是管理员的用户/角色管理页会一直 403。
--
--   本脚本只补「管理台骨架真正用到的」菜单授权：系统管理目录 + 用户管理 + 角色管理
--   及其按钮权限。不授予菜单管理/字典/监控等本次没用到的菜单。
-- =============================================================================

SET NAMES utf8mb4;

-- ---------------------------------------------------------------------------
-- 1. 给 admin 角色补用户管理 / 角色管理的菜单授权
--    菜单 ID 沿用 RuoYi 初始化脚本 sql/ry_20231130.sql：
--      1    系统管理（目录）
--      100  用户管理   system:user:list
--      101  角色管理   system:role:list
--      1000-1006 用户查询/新增/修改/删除/导出/导入/重置密码
--      1007-1011 角色查询/新增/修改/删除/导出
--    用 INSERT ... SELECT ... WHERE NOT EXISTS 保证幂等，重复执行不会主键冲突。
-- ---------------------------------------------------------------------------
INSERT INTO sys_role_menu (role_id, menu_id)
SELECT r.role_id, m.menu_id
FROM sys_role r
JOIN (
    SELECT 1 AS menu_id UNION ALL
    SELECT 100 UNION ALL
    SELECT 101 UNION ALL
    SELECT 1000 UNION ALL
    SELECT 1001 UNION ALL
    SELECT 1002 UNION ALL
    SELECT 1003 UNION ALL
    SELECT 1004 UNION ALL
    SELECT 1005 UNION ALL
    SELECT 1006 UNION ALL
    SELECT 1007 UNION ALL
    SELECT 1008 UNION ALL
    SELECT 1009 UNION ALL
    SELECT 1010 UNION ALL
    SELECT 1011
) m
WHERE r.role_key = 'admin'
  AND NOT EXISTS (
      SELECT 1 FROM sys_role_menu rm
      WHERE rm.role_id = r.role_id AND rm.menu_id = m.menu_id
  );

-- ---------------------------------------------------------------------------
-- 2. 收尾核对：打印 admin 角色实际拿到的菜单权限，便于人工确认
--    期望 system:user:list / system:user:edit / system:role:list 等出现在结果里。
-- ---------------------------------------------------------------------------
SELECT r.role_id,
       r.role_key,
       COUNT(rm.menu_id)                AS granted_menu_count,
       GROUP_CONCAT(m.perms ORDER BY m.menu_id) AS granted_perms
FROM sys_role r
LEFT JOIN sys_role_menu rm ON rm.role_id = r.role_id
LEFT JOIN sys_menu m       ON m.menu_id = rm.menu_id AND m.perms <> ''
WHERE r.role_key = 'admin'
GROUP BY r.role_id, r.role_key;
