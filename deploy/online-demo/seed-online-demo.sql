-- MediTrust online-demo seed / manual reset (fictional data only).
-- Run ONLY against the dedicated online-demo database (e.g. meditrust_online_demo).
-- This resets the OFF-CHAIN database to a fixed initial state. It NEVER touches the chain:
-- old on-chain transactions stay on chain and remain verifiable by their tx hashes.
--
-- Initial state (fixed IDs, fictional):
--   demo_patient / DemoPatient@2026   (patient)
--   demo_doctor  / DemoDoctor@2026    (doctor)
--   demo_admin   / DemoAdmin@2026     (admin)
--   hospital/department/appointment/record 900001; record 900001 is COMPLETED (v1) and can be
--   signed -> evidenced -> verified again with a real chain transaction.
--   The evidence row for 900001 carries the local marker 'demo-local-seed-not-onchain'
--   (NOT a real receipt). isRealChainReceipt() rejects it: both list APIs and the verify
--   response show PENDING with no txHash/block/contract/evidenceTime, and signing/evidencing
--   overwrites it with a real receipt.
--   The doctor's signing key fields are NULL so the backend generates a fresh key with the
--   locally-injected MEDITRUST_SIGN_MASTER_KEY on first sign.
--
-- Usage: mysql --default-character-set=utf8mb4 -uroot -p -D meditrust_online_demo < deploy/online-demo/seed-online-demo.sql
-- or:    pwsh deploy/online-demo/scripts/reset-online-demo.ps1 -EnvFile <local env file>

SET NAMES utf8mb4;

SET @demo_patient_info_id = 900001;
SET @demo_doctor_info_id  = 900002;
SET @demo_admin_info_id   = 900003;
SET @demo_patient_sys_id  = 900001;
SET @demo_doctor_sys_id   = 900002;
SET @demo_admin_sys_id    = 900003;
SET @demo_hospital_id     = 900001;
SET @demo_department_id   = 900001;
SET @demo_appointment_id  = 900001;
SET @demo_record_id       = 900001;

-- cleanup: wipe all demo business data and demo accounts (children first)
DELETE FROM medical_record_evidence;
DELETE FROM medical_record_version;
DELETE FROM medical_record_authorization;
DELETE FROM medical_record;
DELETE FROM appointments;
DELETE FROM med_department;
DELETE FROM med_hospital;
DELETE FROM medical_audit_log;
DELETE FROM sys_logininfor;
DELETE FROM sys_oper_log;
DELETE FROM medical_user_profile;
DELETE FROM sys_user_role;
DELETE FROM sys_role_menu;
DELETE FROM sys_menu;
DELETE FROM sys_role_dept;
DELETE FROM sys_user_post;
DELETE FROM sys_user;
DELETE FROM info;
DELETE FROM sys_role;

ALTER TABLE medical_record_evidence AUTO_INCREMENT = 1;
ALTER TABLE medical_record_version AUTO_INCREMENT = 1;
ALTER TABLE medical_record_authorization AUTO_INCREMENT = 1;
ALTER TABLE medical_record AUTO_INCREMENT = 900001;
ALTER TABLE appointments AUTO_INCREMENT = 900001;
ALTER TABLE medical_audit_log AUTO_INCREMENT = 1;
ALTER TABLE sys_logininfor AUTO_INCREMENT = 1;
ALTER TABLE sys_oper_log AUTO_INCREMENT = 1;

-- roles: only the three demo roles (ids fixed for repeatable output)
INSERT INTO sys_role (role_id, role_name, role_key, role_sort, data_scope, menu_check_strictly, dept_check_strictly, status, del_flag, create_by, create_time, remark)
VALUES
(102, '患者', 'patient', 3, '1', 1, 1, '0', '0', 'demo-seed', NOW(), 'online-demo role: patient'),
(103, '医生', 'doctor', 4, '1', 1, 1, '0', '0', 'demo-seed', NOW(), 'online-demo role: doctor'),
(104, '管理员', 'admin', 1, '1', 1, 1, '0', '0', 'demo-seed', NOW(), 'online-demo role: admin');

-- sys_user: only the three demo accounts. BCrypt hashes are the fixed seed passwords
-- (DemoPatient@2026 / DemoDoctor@2026 / DemoAdmin@2026), same values as deploy/local-demo/seed-demo.sql.
INSERT INTO sys_user (user_id, dept_id, user_name, nick_name, user_type, email, phonenumber, sex, avatar, password, status, del_flag, login_ip, login_date, create_by, create_time, update_by, update_time, remark)
VALUES
(@demo_patient_sys_id, 103, 'demo_patient', '演示患者甲', '00', 'demo_patient@example.invalid', '13800000001', '0', '', '$2b$10$pwhzdoJ4tcquB8MqlwIUSOmoYT00YpX0Vo3ZgAbe1fj3v.Al4fh0K', '0', '0', '127.0.0.1', NOW(), 'demo-seed', NOW(), '', NOW(), 'online-demo fictional patient'),
(@demo_doctor_sys_id,  103, 'demo_doctor',  '演示医生乙', '00', 'demo_doctor@example.invalid',  '13800000002', '1', '', '$2b$10$WSXymV/6B2d6o4uE3PRXZ.Sh3YPRv.JdgLL9XMMD.t13o2R8v9Jxe', '0', '0', '127.0.0.1', NOW(), 'demo-seed', NOW(), '', NOW(), 'online-demo fictional doctor'),
(@demo_admin_sys_id,   103, 'demo_admin',   '演示管理员', '00', 'demo_admin@example.invalid',   '13800000003', '1', '', '$2b$10$kD.2aqWcFhL.UCMoYseLu.1MNjxRloRNjkkXjQ/8XJzQ3b7UnVlZq', '0', '0', '127.0.0.1', NOW(), 'demo-seed', NOW(), '', NOW(), 'online-demo fictional admin');

INSERT INTO sys_user_role (user_id, role_id) VALUES
(@demo_patient_sys_id, 102),
(@demo_doctor_sys_id, 103),
(@demo_admin_sys_id, 104);

-- Admin menu definitions and grants: RuoYi's /system/user/** and /system/role/** endpoints
-- use @PreAuthorize system:user:list / system:role:list; permissions come from sys_menu via
-- sys_role_menu. The dedicated online-demo database may have an EMPTY sys_menu table (the
-- base RuoYi menu rows are not installed there), so role_menu rows alone grant nothing.
-- Seed BOTH halves of the same T4 admin skeleton as sql/upgrade_t4_admin_menu.sql:
-- directory 1, user management 100 + buttons 1000-1006, role management 101 + buttons 1007-1011.
-- Without these rows demo_admin logs in but both list endpoints return 403.
INSERT INTO sys_menu (menu_id, menu_name, parent_id, order_num, path, component, is_frame, is_cache, menu_type, visible, status, perms, icon, create_by, create_time, remark)
VALUES
(1,    '系统管理', 0,   1, 'system', NULL,                  1, 0, 'M', '0', '0', '',                    'system',  'demo-seed', NOW(), '系统管理目录'),
(100,  '用户管理', 1,   1, 'user',   'system/user/index',    1, 0, 'C', '0', '0', 'system:user:list',    'user',    'demo-seed', NOW(), '用户管理菜单'),
(101,  '角色管理', 1,   2, 'role',   'system/role/index',    1, 0, 'C', '0', '0', 'system:role:list',    'peoples', 'demo-seed', NOW(), '角色管理菜单'),
(1000, '用户查询', 100, 1, '',       '',                      1, 0, 'F', '0', '0', 'system:user:query',   '#',       'demo-seed', NOW(), ''),
(1001, '用户新增', 100, 2, '',       '',                      1, 0, 'F', '0', '0', 'system:user:add',     '#',       'demo-seed', NOW(), ''),
(1002, '用户修改', 100, 3, '',       '',                      1, 0, 'F', '0', '0', 'system:user:edit',    '#',       'demo-seed', NOW(), ''),
(1003, '用户删除', 100, 4, '',       '',                      1, 0, 'F', '0', '0', 'system:user:remove',  '#',       'demo-seed', NOW(), ''),
(1004, '用户导出', 100, 5, '',       '',                      1, 0, 'F', '0', '0', 'system:user:export',  '#',       'demo-seed', NOW(), ''),
(1005, '用户导入', 100, 6, '',       '',                      1, 0, 'F', '0', '0', 'system:user:import',  '#',       'demo-seed', NOW(), ''),
(1006, '重置密码', 100, 7, '',       '',                      1, 0, 'F', '0', '0', 'system:user:resetPwd','#',       'demo-seed', NOW(), ''),
(1007, '角色查询', 101, 1, '',       '',                      1, 0, 'F', '0', '0', 'system:role:query',   '#',       'demo-seed', NOW(), ''),
(1008, '角色新增', 101, 2, '',       '',                      1, 0, 'F', '0', '0', 'system:role:add',     '#',       'demo-seed', NOW(), ''),
(1009, '角色修改', 101, 3, '',       '',                      1, 0, 'F', '0', '0', 'system:role:edit',    '#',       'demo-seed', NOW(), ''),
(1010, '角色删除', 101, 4, '',       '',                      1, 0, 'F', '0', '0', 'system:role:remove',  '#',       'demo-seed', NOW(), ''),
(1011, '角色导出', 101, 5, '',       '',                      1, 0, 'F', '0', '0', 'system:role:export',  '#',       'demo-seed', NOW(), '');

INSERT INTO sys_role_menu (role_id, menu_id) VALUES
    (104, 1), (104, 100), (104, 101),
    (104, 1000), (104, 1001), (104, 1002), (104, 1003), (104, 1004), (104, 1005), (104, 1006),
    (104, 1007), (104, 1008), (104, 1009), (104, 1010), (104, 1011);

-- medical business account (info)
INSERT INTO info (id, name, gender, age, user_type, password, email, avatar)
VALUES
(@demo_patient_info_id, '演示患者甲', '1', 28, 1, '$2b$10$pwhzdoJ4tcquB8MqlwIUSOmoYT00YpX0Vo3ZgAbe1fj3v.Al4fh0K', 'demo_patient@example.invalid', NULL),
(@demo_doctor_info_id,  '演示医生乙', '0', 40, 2, '$2b$10$WSXymV/6B2d6o4uE3PRXZ.Sh3YPRv.JdgLL9XMMD.t13o2R8v9Jxe', 'demo_doctor@example.invalid',  NULL),
(@demo_admin_info_id,   '演示管理员', '0', 35, 3, '$2b$10$kD.2aqWcFhL.UCMoYseLu.1MNjxRloRNjkkXjQ/8XJzQ3b7UnVlZq', 'demo_admin@example.invalid',   NULL);

-- medical_user_profile: doctor signing key fields intentionally NULL (generated on first sign
-- with the current local MEDITRUST_SIGN_MASTER_KEY; no key material is stored in this file).
INSERT INTO medical_user_profile (sys_user_id, info_id, medical_role, chain_user_id, chain_address, chain_identity_name, legacy_login_name, real_name, status, sign_pub_key, sign_priv_key_cipher, create_time, update_time)
VALUES
(@demo_patient_sys_id, @demo_patient_info_id, 'patient', @demo_patient_info_id, NULL, '演示患者甲', 'demo_patient', '演示患者甲', '0', NULL, NULL, NOW(), NOW()),
(@demo_doctor_sys_id,  @demo_doctor_info_id,  'doctor',  @demo_doctor_info_id,  NULL, '演示医生乙', 'demo_doctor',  '演示医生乙', '0', NULL, NULL, NOW(), NOW()),
(@demo_admin_sys_id,   @demo_admin_info_id,   'admin',   @demo_admin_info_id,   NULL, '演示管理员', 'demo_admin',   '演示管理员', '0', NULL, NULL, NOW(), NOW());

-- hospital/department
INSERT INTO med_hospital (id, hospital_name, hospital_code, status, sort_no, create_by, create_time, update_by, update_time)
VALUES (@demo_hospital_id, '演示总医院', 'DEMO-HOSP-001', '0', 1, 'demo-seed', NOW(), '', NOW());

INSERT INTO med_department (id, hospital_id, department_name, department_code, status, sort_no, create_by, create_time, update_by, update_time)
VALUES (@demo_department_id, @demo_hospital_id, '全科医学科', 'DEMO-DEPT-001', '0', 1, 'demo-seed', NOW(), '', NOW());

-- appointment
-- 列清单对齐权威 schema（appointments 没有 appointment_time / registration_fee；patient / doctor 是 NOT NULL 且无默认值）
INSERT INTO appointments (id, patient_name, patient, doctor_name, doctor, hospital_name, department, patient_id, doctor_id, patient_sys_user_id, doctor_sys_user_id, hospital_id, department_id, status, create_by, update_by, update_time)
VALUES (@demo_appointment_id, '演示患者甲', '演示患者甲', '演示医生乙', '演示医生乙', '演示总医院', '全科医学科', @demo_patient_info_id, @demo_doctor_info_id, @demo_patient_sys_id, @demo_doctor_sys_id, @demo_hospital_id, @demo_department_id, 'COMPLETED', 'demo-seed', 'demo-seed', NOW());

-- medical record: COMPLETED v1 (legacy v1 canonical, hash already computed) so it can be signed/evidenced again.
INSERT INTO medical_record (id, patient_id, doctor_id, patient_sys_user_id, doctor_sys_user_id, hospital_id, department_id, appointment_id, patient_name, doctor_name, hospital_name, department, registration_info, past_medical_history, current_medical_history, status, version_no, content_hash, create_by, update_by, created_at, update_time)
VALUES (
 @demo_record_id, @demo_patient_info_id, @demo_doctor_info_id, @demo_patient_sys_id, @demo_doctor_sys_id, @demo_hospital_id, @demo_department_id, @demo_appointment_id,
 '演示患者甲', '演示医生乙', '演示总医院', '全科医学科',
 '主诉：咽痛2天；过敏史：无；初步诊断：急性咽炎（演示）',
 '既往体健，无慢性病史（演示数据）',
 '建议清淡饮食、多饮水；对症观察3天；必要时复诊（演示数据）',
 'COMPLETED', 1,
 '4dfa04e459b7ce715a3c2c62e34fba58eaa2a84ea9ac28c6953524fbbf25dde5',
 'demo-seed', 'demo-seed', NOW(), NOW()
);

-- version snapshot (v1 canonical)
INSERT INTO medical_record_version (record_id, version_no, change_type, snapshot, content_hash, doctor_signature, canonical_version, template_version, created_by, created_at)
VALUES (
 @demo_record_id, 1, 'COMPLETE',
 '{"appointmentId":900001,"currentMedicalHistory":"建议清淡饮食、多饮水；对症观察3天；必要时复诊（演示数据）","department":"全科医学科","departmentId":900001,"doctorId":900002,"doctorName":"演示医生乙","hospitalId":900001,"hospitalName":"演示总医院","pastMedicalHistory":"既往体健，无慢性病史（演示数据）","patientId":900001,"patientName":"演示患者甲","recordId":900001,"registrationInfo":"主诉：咽痛2天；过敏史：无；初步诊断：急性咽炎（演示）","versionNo":1}',
 '4dfa04e459b7ce715a3c2c62e34fba58eaa2a84ea9ac28c6953524fbbf25dde5',
 'MEUCICYmt6aYugr2KG/QnL1FCCenRko1oT9bE/c3Eaa5SivxAiEAvp8+WlX2cZ+E9cTdY39Oa0xinRk+dxZLhtsSrG+9oqQ=',
 1, NULL, @demo_doctor_info_id, NOW()
);

-- local seed marker (NOT a real chain receipt): isRealChainReceipt() returns false, so the list
-- and verify APIs must show evidenceStatus=PENDING and no txHash/block/contract/evidenceTime;
-- the next sign replaces this row.
INSERT INTO medical_record_evidence (record_id, version_no, content_hash, doctor_signature, signer_pub_key, tx_hash, block_number, contract_address, evidence_time, status, fail_reason, operator_id, created_at, updated_at)
VALUES (
 @demo_record_id, 1,
 '4dfa04e459b7ce715a3c2c62e34fba58eaa2a84ea9ac28c6953524fbbf25dde5',
 'MEUCICYmt6aYugr2KG/QnL1FCCenRko1oT9bE/c3Eaa5SivxAiEAvp8+WlX2cZ+E9cTdY39Oa0xinRk+dxZLhtsSrG+9oqQ=',
 'MFkwEwYHKoZIzj0CAQYIKoZIzj0DAQcDQgAEMhmVWSbSwx6SCEFdwti2SuGD2M2Qd5p7UQKaDv/Pc5rmOqCgsUixD1+U0QnlBynuPJ7MwarVFoTR+M+rVR3kIg==',
 'demo-local-seed-not-onchain', '0', 'demo-local-seed', UNIX_TIMESTAMP(), 'EVIDENCED', NULL, @demo_doctor_info_id, NOW(), NOW()
);

SELECT 'online-demo seed/reset complete (off-chain DB only; chain untouched)' AS result,
 (SELECT COUNT(*) FROM sys_user WHERE user_id IN (900001,900002,900003)) AS demo_users,
 (SELECT COUNT(*) FROM sys_role WHERE role_key IN ('patient','doctor','admin')) AS demo_roles,
 (SELECT COUNT(*) FROM sys_user_role WHERE user_id=900003 AND role_id=104) AS admin_binding,
 (SELECT COUNT(*) FROM sys_menu WHERE menu_id IN (1,100,101,1000,1001,1002,1003,1004,1005,1006,1007,1008,1009,1010,1011)) AS admin_menu_definitions,
 (SELECT COUNT(*) FROM sys_role_menu WHERE role_id=104) AS admin_menu_grants,
 (SELECT COUNT(*) FROM medical_record WHERE id=900001) AS demo_records,
 (SELECT COUNT(*) FROM medical_record_evidence WHERE record_id=900001) AS demo_evidence,
 (SELECT status FROM medical_record WHERE id=900001) AS record_status;
