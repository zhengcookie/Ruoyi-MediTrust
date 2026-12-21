# 医疗身份 / 数据基线声明（权威判定）

> 状态：生效（issue #61 第 1 步「基线闸门」产出，2026-12-13）
> 依据：对本地库 `meditrust` 的只读核对（见 `docs/adr/0004-medical-actor-identity-seam.md`），不是对 dump 文件的推测。
> 何时看本文：任何与「哪张表/哪列才是真的」有关的判断，先看这里，再看单个 SQL 脚本。

## 1. 一个判断句

**权威基线 = 单数表 + `medical_user_profile` 演进模型**，由 `sql/upgrade_t1_identity.sql` / `upgrade_t2_medical_model.sql` / `upgrade_t10_identity_seam.sql` 增量演进得到；
`sql/meditrust-chain.sql` 是历史 Navicat 导出（复数表 `users` / `medical_records`、姓名版 `appointments`），**只作历史参考，不是权威 schema**。

判据（任一条成立即可否证「复数模型是权威」）：

| 判据 | 实测 |
| --- | --- |
| 复数表是否有数据 | `users` 0 行、`medical_records` 0 行 |
| 业务代码写的是哪套 | `BlockServiceImpl` / `AppointmentsMapper` / `MedicalRecordMapper` 全部读写单数表 |
| 稳定 ID 在哪 | `appointments.patient_id/doctor_id`、`medical_record.patient_id/doctor_id`（T2 回填，0 未映射） |

## 2. 权威对象清单

| 对象 | 角色 | 权威性 |
| --- | --- | --- |
| `sys_user` / `sys_role` / `sys_user_role` | 唯一认证主体 + 角色授予 | 权威 |
| `medical_user_profile` | `sys_user` 的 1:1 医疗身份扩展 | 权威（`sys_user_id` 为 PK） |
| `info` / `users` | 历史业务账号 / 链上账号的**迁移源** | 只读迁移源，不再写入为新账号 |
| `appointments` / `medical_record` | 业务数据 | 权威；归属以 `*_sys_user_id` 为准，姓名字段只作展示快照 |
| `med_hospital` / `med_department` | 机构/科室字典 | 权威 |
| `medical_record_authorization` / `medical_record_version` / `medical_record_evidence` / `medical_audit_log` | 授权 / 版本 / 证据 / 审计 | 权威 |
| `medical_records` / `users`（复数） | 历史导出模型 | **非权威**，空表，禁止新代码依赖 |

## 3. 不变量（违反即为缺陷）

1. `medical_user_profile.sys_user_id` 是唯一授权主体；`info_id` 只是历史映射，**不得**用于授权判定。
2. `sys_user_id` 与 `info_id` **不相等**（当前 1↔10、105↔2、106↔3、107↔8、108↔9），任何「两 ID 同值」假设都是错的。
3. 资源归属只看 `*_sys_user_id`；`patient_name`/`doctor_name` 是展示快照，随时可能与 `sys_user.nick_name` 不一致。
4. 未绑定医疗档案的 `sys_user`（如 `ry`/common）**登录可用但医疗接口必须 403**，不做任何运行时自动绑定。
5. `medical_user_profile.legacy_login_name` 仅是认证阶段的账号定位别名（`info.name` 受控回填、唯一），**不参与授权**；重名/多义一律 fail-closed。

## 4. 当前数据快照（2026-12-13 实测，作为迁移前基线）

```
sys_user        6   (1 admin, 2 ry(common), 105 t@test.com, 106 z2132085753@qq.com, 107 2132085753@qq.com, 108 z2132085753@outlook.com)
sys_role        4   (1 admin, 2 common, 100 patient, 101 doctor)
sys_user_role   6   (1→admin, 2→common, 105→doctor, 106/107/108→patient)
medical_user_profile 5
info            5   (2 testdoc/doctor, 3 zheng/patient, 8 cookie/patient, 9 zhangsan/patient, 10 admin/admin)
appointments   14   (patient_id/doctor_id 各 0 未映射)
medical_record 13   (patient_id/doctor_id 各 0 未映射)
```

`medical_user_profile` 真实映射：

```
sys_user_id  info_id  medical_role  chain_user_id  real_name  status
1            10       admin         10             admin      0
105          2        doctor        2              testdoc    0
106          3        patient       3              zheng      0
107          8        patient       8              cookie     0
108          9        patient       9              zhangsan   0
```

## 5. 迁移前检查清单（执行 `upgrade_t10_identity_seam.sql` 前逐条过）

- [ ] **基线确认**：`sys_user`=6、`sys_role`=4、`sys_user_role`=6、`medical_user_profile`=5、`info`=5；与第 4 节一致（不一致先查是谁改了库，不要直接迁移）。
- [ ] **角色回填**：`patient`/`doctor` 两个 `sys_role` 存在（T1 已建）；每个医疗 profile 的 `medical_role` 都能在 `sys_user_role` 找到同名 `role_key`（当前 5/5 成立）。
- [ ] **档案回填**：`medical_user_profile.info_id` 全部非空且能 JOIN 到 `info.id`；`info_id` 在 profile 内唯一（`uk_med_profile_info` 保证）。
- [ ] **未映射行**：`appointments`/`medical_record` 的 `patient_id`/`doctor_id` 未映射数为 0（不为 0 则新列回填会留空，必须先处理）。
- [ ] **备份**：迁移前做一次逻辑备份（`mysqldump meditrust`），并记录 `SELECT COUNT(*)` 前后对照。
- [ ] **只读校验**：迁移脚本末尾的对账 SELECT 全部为 0 未映射，才继续第 5 步（切入口）。
- [ ] **再切入口**：库改完、代码改完、全量测试过，才重启后端切到新身份缝。

## 6. 相关文件

- 迁移：`HRIP_Backend_match/sql/upgrade_t10_identity_seam.sql`
- 迁移（#82 长邮箱）：`HRIP_Backend_match/sql/upgrade_t12_register_login_email.sql` —— `sys_user.user_name` 30→50，供 31-50 字符邮箱作登录名；只加宽，不提供回滚脚本（回滚会截断登录名）
- 决策：`docs/adr/0004-medical-actor-identity-seam.md`
- 术语：`GLOSSARY.md`
- 非权威脚本标注：`HRIP_Backend_match/sql/meditrust-chain.sql` 文件头
