-- MediTrust local-demo seed/reset (fictional data only).
-- Repeatable: deletes demo-ID rows then re-inserts.
-- Run against meditrust DB: mysql --default-character-set=utf8mb4 -uroot -p -D meditrust < deploy/local-demo/seed-demo.sql

SET NAMES utf8mb4;

-- demo fixed IDs (high range to avoid collisions)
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

-- cleanup (children first)
DELETE FROM medical_record_evidence WHERE record_id = @demo_record_id;
DELETE FROM medical_record_version  WHERE record_id = @demo_record_id;
DELETE FROM medical_record_authorization WHERE record_id = @demo_record_id;
DELETE FROM medical_record WHERE id = @demo_record_id;
DELETE FROM appointments WHERE id = @demo_appointment_id;
DELETE FROM med_department WHERE id = @demo_department_id;
DELETE FROM med_hospital WHERE id = @demo_hospital_id;
DELETE FROM medical_user_profile WHERE sys_user_id IN (@demo_patient_sys_id,@demo_doctor_sys_id,@demo_admin_sys_id);
DELETE FROM sys_user_role WHERE user_id IN (@demo_patient_sys_id,@demo_doctor_sys_id,@demo_admin_sys_id);
DELETE FROM sys_user WHERE user_id IN (@demo_patient_sys_id,@demo_doctor_sys_id,@demo_admin_sys_id);
DELETE FROM info WHERE id IN (@demo_patient_info_id,@demo_doctor_info_id,@demo_admin_info_id);

-- sys_user (BCrypt hashes for DemoPatient@2026 / DemoDoctor@2026 / DemoAdmin@2026)
INSERT INTO sys_user (user_id, dept_id, user_name, nick_name, user_type, email, phonenumber, sex, avatar, password, status, del_flag, login_ip, login_date, create_by, create_time, update_by, update_time, remark)
VALUES
(@demo_patient_sys_id, 103, 'demo_patient', '演示患者甲', '00', 'demo_patient@example.invalid', '13800000001', '0', '', '$2b$10$pwhzdoJ4tcquB8MqlwIUSOmoYT00YpX0Vo3ZgAbe1fj3v.Al4fh0K', '0', '0', '127.0.0.1', NOW(), 'demo-seed', NOW(), '', NOW(), 'local-demo fictional patient'),
(@demo_doctor_sys_id,  103, 'demo_doctor',  '演示医生乙', '00', 'demo_doctor@example.invalid',  '13800000002', '1', '', '$2b$10$WSXymV/6B2d6o4uE3PRXZ.Sh3YPRv.JdgLL9XMMD.t13o2R8v9Jxe', '0', '0', '127.0.0.1', NOW(), 'demo-seed', NOW(), '', NOW(), 'local-demo fictional doctor'),
(@demo_admin_sys_id,   103, 'demo_admin',   '演示管理员',  '00', 'demo_admin@example.invalid',   '13800000003', '1', '', '$2b$10$kD.2aqWcFhL.UCMoYseLu.1MNjxRloRNjkkXjQ/8XJzQ3b7UnVlZq', '0', '0', '127.0.0.1', NOW(), 'demo-seed', NOW(), '', NOW(), 'local-demo fictional admin');

-- ensure medical roles exist (idempotent) then bind
INSERT INTO sys_role (role_name, role_key, role_sort, data_scope, menu_check_strictly, dept_check_strictly, status, del_flag, create_by, create_time, remark)
SELECT '患者', 'patient', 3, '1', 1, 1, '0', '0', 'demo-seed', NOW(), '医疗角色：患者'
WHERE NOT EXISTS (SELECT 1 FROM sys_role WHERE role_key = 'patient');
INSERT INTO sys_role (role_name, role_key, role_sort, data_scope, menu_check_strictly, dept_check_strictly, status, del_flag, create_by, create_time, remark)
SELECT '医生', 'doctor', 4, '1', 1, 1, '0', '0', 'demo-seed', NOW(), '医疗角色：医生'
WHERE NOT EXISTS (SELECT 1 FROM sys_role WHERE role_key = 'doctor');

INSERT INTO sys_user_role (user_id, role_id)
SELECT @demo_patient_sys_id, role_id FROM sys_role WHERE role_key='patient' LIMIT 1;
INSERT INTO sys_user_role (user_id, role_id)
SELECT @demo_doctor_sys_id, role_id FROM sys_role WHERE role_key='doctor' LIMIT 1;
INSERT INTO sys_user_role (user_id, role_id)
SELECT @demo_admin_sys_id, role_id FROM sys_role WHERE role_key='admin' LIMIT 1;

-- medical business account (info)
INSERT INTO info (id, name, gender, age, user_type, password, email, avatar)
VALUES
(@demo_patient_info_id, '演示患者甲', '1', 28, 1, '$2b$10$pwhzdoJ4tcquB8MqlwIUSOmoYT00YpX0Vo3ZgAbe1fj3v.Al4fh0K', 'demo_patient@example.invalid', NULL),
(@demo_doctor_info_id,  '演示医生乙', '0', 40, 2, '$2b$10$WSXymV/6B2d6o4uE3PRXZ.Sh3YPRv.JdgLL9XMMD.t13o2R8v9Jxe', 'demo_doctor@example.invalid',  NULL),
(@demo_admin_info_id,   '演示管理员', '0', 35, 3, '$2b$10$kD.2aqWcFhL.UCMoYseLu.1MNjxRloRNjkkXjQ/8XJzQ3b7UnVlZq', 'demo_admin@example.invalid',   NULL);

-- medical_user_profile (doctor has pre-generated demo signing key pair encrypted with demo master key)
INSERT INTO medical_user_profile (sys_user_id, info_id, medical_role, chain_user_id, chain_address, chain_identity_name, legacy_login_name, real_name, status, sign_pub_key, sign_priv_key_cipher, create_time, update_time)
VALUES
(@demo_patient_sys_id, @demo_patient_info_id, 'patient', @demo_patient_info_id, NULL, '演示患者甲', 'demo_patient', '演示患者甲', '0', NULL, NULL, NOW(), NOW()),
(@demo_doctor_sys_id,  @demo_doctor_info_id,  'doctor',  @demo_doctor_info_id,  NULL, '演示医生乙', 'demo_doctor',  '演示医生乙', '0',
 'MFkwEwYHKoZIzj0CAQYIKoZIzj0DAQcDQgAEMhmVWSbSwx6SCEFdwti2SuGD2M2Qd5p7UQKaDv/Pc5rmOqCgsUixD1+U0QnlBynuPJ7MwarVFoTR+M+rVR3kIg==',
 '8LcrOCkH651NfCnyGPgOMWIfjzP+4sJ1Fjav1CpwJZJA8N0ry3VmL5/RsSdY7G7KioIXkyB5lgPa0OdxeiVH+PWrQjZJL6WTagSOYUxVH0+P+Mbpu+Qhi5qpBhHrfaM=',
 NOW(), NOW()),
(@demo_admin_sys_id,   @demo_admin_info_id,   'admin',   @demo_admin_info_id,   NULL, '演示管理员', 'demo_admin',   '演示管理员', '0', NULL, NULL, NOW(), NOW());

-- hospital/department
INSERT INTO med_hospital (id, hospital_name, hospital_code, status, sort_no, create_by, create_time, update_by, update_time)
VALUES (@demo_hospital_id, '演示总医院', 'DEMO-HOSP-001', '0', 1, 'demo-seed', NOW(), '', NOW())
ON DUPLICATE KEY UPDATE hospital_name=VALUES(hospital_name), status='0', update_by='demo-seed', update_time=NOW();

INSERT INTO med_department (id, hospital_id, department_name, department_code, status, sort_no, create_by, create_time, update_by, update_time)
VALUES (@demo_department_id, @demo_hospital_id, '全科医学科', 'DEMO-DEPT-001', '0', 1, 'demo-seed', NOW(), '', NOW())
ON DUPLICATE KEY UPDATE department_name=VALUES(department_name), status='0', update_by='demo-seed', update_time=NOW();

-- appointment
-- S1：同时写入 sys_user_id 归属列（授权/读写判定只认 sys_user_id；info_id 仅历史映射）
-- 列清单必须与仓库 schema 一致：基线见 sql/meditrust-chain.sql（patient/doctor 为 NOT NULL 且无默认值），
-- t2 加 *_id/status/审计列，t10 加 patient_sys_user_id/doctor_sys_user_id。
INSERT INTO appointments (id, patient_name, patient, doctor_name, doctor, hospital_name, department, patient_id, doctor_id, patient_sys_user_id, doctor_sys_user_id, hospital_id, department_id, status, create_by, update_by, update_time)
VALUES (@demo_appointment_id, '演示患者甲', '演示患者甲', '演示医生乙', '演示医生乙', '演示总医院', '全科医学科', @demo_patient_info_id, @demo_doctor_info_id, @demo_patient_sys_id, @demo_doctor_sys_id, @demo_hospital_id, @demo_department_id, 'COMPLETED', 'demo-seed', 'demo-seed', NOW())
ON DUPLICATE KEY UPDATE status=VALUES(status), patient_sys_user_id=VALUES(patient_sys_user_id), doctor_sys_user_id=VALUES(doctor_sys_user_id), update_by='demo-seed', update_time=NOW();

-- medical record (EVIDENCED)
INSERT INTO medical_record (id, patient_id, doctor_id, patient_sys_user_id, doctor_sys_user_id, hospital_id, department_id, appointment_id, patient_name, doctor_name, hospital_name, department, registration_info, past_medical_history, current_medical_history, status, version_no, content_hash, create_by, update_by, created_at, update_time)
VALUES (
 @demo_record_id, @demo_patient_info_id, @demo_doctor_info_id, @demo_patient_sys_id, @demo_doctor_sys_id, @demo_hospital_id, @demo_department_id, @demo_appointment_id,
 '演示患者甲', '演示医生乙', '演示总医院', '全科医学科',
 '主诉：咽痛2天；过敏史：无；初步诊断：急性咽炎（演示）',
 '既往体健，无慢性病史（演示数据）',
 '建议清淡饮食、多饮水；对症观察3天；必要时复诊（演示数据）',
 'EVIDENCED', 1,
 'd7398866c7ae8bfeff246d56b9ba07eded1a803be10b95efa0df8ef997887ba3',
 'demo-seed', 'demo-seed', NOW(), NOW()
)
ON DUPLICATE KEY UPDATE status='EVIDENCED', content_hash=VALUES(content_hash), update_by='demo-seed', update_time=NOW();

-- version snapshot
INSERT INTO medical_record_version (record_id, version_no, change_type, snapshot, content_hash, doctor_signature, created_by, created_at)
VALUES (
 @demo_record_id, 1, 'COMPLETE',
 '{"appointmentId":900001,"currentMedicalHistory":"建议清淡饮食、多饮水；对症观察3天；必要时复诊（演示数据）","department":"全科医学科","departmentId":900001,"doctorId":900002,"doctorName":"演示医生乙","hospitalId":900001,"hospitalName":"演示总医院","pastMedicalHistory":"既往体健，无慢性病史（演示数据）","patientId":900001,"patientName":"演示患者甲","recordId":900001,"registrationInfo":"主诉：咽痛2天；过敏史：无；初步诊断：急性咽炎（演示）","versionNo":1}',
 'd7398866c7ae8bfeff246d56b9ba07eded1a803be10b95efa0df8ef997887ba3',
 'MEUCIAo2GMYaoDdlgZm4CYRIcfO24HKAHUDtEDd/Kjq8uwlOAiEAiQs+STsCjtkr1ssuR9IdDDtKexrdz4i8h/6tHHQcRNY=',
 @demo_doctor_info_id, NOW()
)
ON DUPLICATE KEY UPDATE content_hash=VALUES(content_hash), doctor_signature=VALUES(doctor_signature), snapshot=VALUES(snapshot);

-- evidence row (local receipt; on a real chain this would be created by storeEvidence)
INSERT INTO medical_record_evidence (record_id, version_no, content_hash, doctor_signature, signer_pub_key, tx_hash, block_number, contract_address, evidence_time, status, fail_reason, operator_id, created_at, updated_at)
VALUES (
 @demo_record_id, 1,
 'd7398866c7ae8bfeff246d56b9ba07eded1a803be10b95efa0df8ef997887ba3',
 'MEUCIAo2GMYaoDdlgZm4CYRIcfO24HKAHUDtEDd/Kjq8uwlOAiEAiQs+STsCjtkr1ssuR9IdDDtKexrdz4i8h/6tHHQcRNY=',
 'MFkwEwYHKoZIzj0CAQYIKoZIzj0DAQcDQgAEMhmVWSbSwx6SCEFdwti2SuGD2M2Qd5p7UQKaDv/Pc5rmOqCgsUixD1+U0QnlBynuPJ7MwarVFoTR+M+rVR3kIg==',
 'demo-local-seed-not-onchain', '0', 'demo-local-seed', UNIX_TIMESTAMP(), 'EVIDENCED', NULL, @demo_doctor_info_id, NOW(), NOW()
)
ON DUPLICATE KEY UPDATE content_hash=VALUES(content_hash), doctor_signature=VALUES(doctor_signature), signer_pub_key=VALUES(signer_pub_key), status='EVIDENCED', fail_reason=NULL, updated_at=NOW();

SELECT 'demo seed/reset complete' AS result,
 (SELECT COUNT(*) FROM sys_user WHERE user_id IN (900001,900002,900003)) AS demo_users,
 (SELECT COUNT(*) FROM medical_record WHERE id=900001) AS demo_records,
 (SELECT COUNT(*) FROM medical_record_evidence WHERE record_id=900001) AS demo_evidence;
