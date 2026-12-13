# ADR-0004 以 MedicalActor 作为医疗身份解析与授权判定的单一缝

- 状态：已接受
- 日期：2026-12-13
- 相关：ADR-0001、docs/upgrade/项目升级前置审计报告.md、docs/upgrade/项目升级实施方案.md、docs/upgrade/任务1-身份认证与数据安全工单.md

## 背景

当前医疗链路存在双身份模型：RuoYi 已具备 `sys_user`/JWT/角色能力，但医疗登录与授权实际走 `BlockController`/`BlockServiceImpl` + `info` 表 + 前端 `localStorage.userId`/`userType`，接口大量信任前端传入 `userId`。链上身份按姓名映射（`MedicalPlatform.nameToUserId`），预约/病历资源也以姓名字符串关联。升级方案已提出收紧 Security、统一登录态、`medical_user_profile` 与去 IDOR，但未定义“身份解析与授权判定”的唯一模块接口，存在修复散落、规则重复、兼容期回退旧路径的风险。

## 决策

- 以 RuoYi `sys_user.user_id` 作为唯一认证/授权主体；医疗身份通过 `medical_user_profile.sys_user_id`（1:1）扩展。`info/users` 仅作为迁移/兼容数据源，不参与运行时授权。
- 在 `ruoyi-system`（医疗域）引入深模块 `MedicalActorResolver`/`MedicalActor` 作为身份缝：从 `SecurityUtils/LoginUser` + `medical_user_profile` 解析当前主体，并提供角色/归属判定（如 `current`、`requireAuthenticated`、`hasRole`、`requirePatient`、`requireDoctor`、`requireOwner` 等等价能力）。Controller/Service 不直接读取请求 `userId`，不直接查询 `info` 做授权。
- 运行时角色以 RuoYi roles/permissions 为准；`medical_user_profile.user_type` 与链上 `UserType` 仅作业务画像/迁移映射，不作接口授权输入。
- `medical_user_profile` 显式保存链身份绑定字段（`chain_user_id`、`chain_identity_name`，可空、可审计）；链上姓名映射仍是适配器细节，本决策不修改合约协议。
- 预约/病历归属判定基于当前 `MedicalActor` + 资源归属字段；规范字段为 `patient_sys_user_id` / `doctor_sys_user_id`（指向 `sys_user.user_id`）。姓名/旧字符串字段仅展示快照或迁移兼容，不作运行时授权依据。
- 迁移采用受控脚本（主路径）+ 必要时人工兜底，不做运行时首登隐式自动绑定。已登录但缺少/不完整 `medical_user_profile` 时 fail-closed，返回明确业务错误，不回退前端 `userId`，不按姓名猜身份。
- 保留 `POST /login` 作为薄兼容适配器，内部走 RuoYi 认证并签发 token；返回 `token` + 最小 actor/profile 信息（至少 `sysUserId`/`username`/`roles`/`medicalUserType`/`profileId`，可含 `displayName`）。不再返回或接收授权用 `userId`；若旧前端展示必须兼容，只可单独命名为 `legacyMedicalUserId` 且后端不信任。

## 理由

- 把分散的身份知识收敛为单一深模块，可让 P0 去 IDOR/角色校验在一处实现并复用，避免每个接口复制判断。
- 以 `sys_user` 为锚点与既有 RuoYi 安全能力一致，减少双主键并存带来的授权歧义。
- fail-closed 与受控迁移优先可审计性和安全性，避免隐式绑定造成错绑。
- 保留 `/login` 兼容适配器可降低前端迁移风险，同时阻断旧 `userId` 授权协议继续扩散。

## 后果

- 需要新增 `medical_user_profile` 及迁移脚本，并逐步为预约/病历补齐 `*_sys_user_id` 归属字段；迁移前未绑定账号会被明确拒绝访问受保护医疗接口。
- 现有 `BlockController`/前端 medical API 需要去除授权用 `userId` 参数，改为基于当前会话与资源归属判定。
- 链相关 workflow 通过 `MedicalActor` 获取链身份绑定信息，但旧合约的姓名映射限制仍存在；链协议演进另行决策。
- `BlockServiceImpl` 的业务编排仍需后续按能力拆分（见架构审查候选 2），本 ADR 只定义身份缝，不处理工作流拆分。