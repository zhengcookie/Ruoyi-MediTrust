# MediTrust 零元在线演示 RUNBOOK（issue #92）

> 本文件只覆盖**在线演示**（本机全栈 + 免费隧道，只暴露 Nginx 入口）。离线演示步骤见 `deploy/local-demo/RUNBOOK.md`（不要修改该目录）。
> 所有演示数据均为虚构；密码、密钥、证书、authtoken 只放本机，不入 git。

## 1. 它是什么

- **拓扑**：公网浏览器 → 免费隧道（cpolar Free，随机 HTTPS 域名）→ `127.0.0.1:8088` Nginx → `/prod-api/` 反代 `127.0.0.1:8085` Spring Boot → MySQL `meditrust_online_demo`（3306）与 Redis（6379，仅本机）；后端另连 WSL 内 FISCO-BCOS 2.9.1 单节点（channel 20210 / RPC 8555）。
- **只暴露 Nginx 一个端口**：8085 / 3306 / 6379 / 20200 / 30300 / 8545 / 8555 都只在本机监听，不映射、不转发。
- **0 元**：本机已装的 MySQL/Redis/Java/Node + WSL 内的 FISCO 单节点 + 免费隧道（cpolar Free 是唯一受支持的公网入口；natapp Free 只有 HTTP，见 §3/§10）。
- **新链、新合约、新账户**：WSL 的 `$HOME/meditrust-demo-chain`（不进仓库）；演示用新的 `MEDITRUST_SIGN_MASTER_KEY` 与 `MEDITRUST_RECORD_KEY`，仅本地 env。
- **三个预置演示账号**（密码公开写在登录页，仅供虚构演示）：

| 账号 | 密码 | 角色 | 入口 |
|---|---|---|---|
| `demo_patient` | `DemoPatient@2026` | 患者 | 患者工作台 / 我的病历 |
| `demo_doctor` | `DemoDoctor@2026` | 医生 | 医生工作台 / 病历管理（签署、存证、验真） |
| `demo_admin` | `DemoAdmin@2026` | 管理员 | 管理后台 |

- **已关闭**：自助注册、发送验证码、找回密码。在线构建 `VITE_ONLINE_DEMO=true` 隐藏注册/忘记密码入口并重定向到 `/login`；后端 `MEDITRUST_REGISTRATION_ENABLED=false` 对 `/register`、`/sendCode`、`/forgetPassword` 一律返回 `code:403`。

## 2. 交付物

```
deploy/online-demo/
  env/online-demo.env.example      环境变量清单（占位/实测示例，无真实密钥）
  nginx/meditrust-online-demo.conf  Nginx 模板（脚本会生成 .runtime/nginx.local.conf 绝对路径版）
  seed-online-demo.sql             在线演示固定种子（重置用）
  scripts/start-online-demo.ps1    一键启动：WSL 链（尽力）→ 后端 → Nginx → cpolar HTTPS 隧道并打印 public URL（-SkipTunnel 仅本地）
  scripts/stop-online-demo.ps1     停止：隧道 → Nginx → 后端（可 -IncludeChain 停链）
  scripts/tunnel-online-demo.ps1   单独开/重启隧道：正常只接受 HTTPS；natapp Free 的 HTTP URL 默认被拒绝
  scripts/reset-online-demo.ps1    手动重置链下数据（不碰链）
  chain/rebuild-demo-chain.sh      重建本地 WSL 演示链（单节点优先）
  chain/deploy-evidence-contract.sh 部署新合约并写 deploy.env
  chain/verification-record.md     链与存证实测记录
  RUNBOOK.md                       本文件
docs/research/online-demo-hosting-options.md  免费隧道/托管调研与官方链接
```

运行期文件（pid、日志、生成的 nginx 配置、tunnel URL）都在 `deploy/online-demo/.runtime/`，已 gitignore。

## 3. 一次性准备

1. **WSL 演示链**：按 `chain/verification-record.md` 执行 `rebuild-demo-chain.sh` 与 `deploy-evidence-contract.sh`（需要 WSL Ubuntu 已装 FISCO-BCOS 2.9.1 二进制与 build_chain.sh；默认路径 `$HOME/fisco-dl/fisco-bcos` 与 `$HOME/fisco-dl/build_chain.sh`，可用 `FISCO_BIN`/`BUILD_CHAIN`/`CONSOLE_REF` 覆盖）。重建前脚本会先停掉旧节点并确认它们已退出，再删除旧节点目录。产物：`$HOME/meditrust-demo-chain/status.env`（rpc 8555 / channel 20210 / p2p 30310）与 `deploy.env`（新合约地址、部署交易、新账户）。
2. **MySQL 建库与表结构**：建库 `meditrust_online_demo`（utf8mb4），在灌种子**之前**先建好业务表结构（空库直接跑 reset 会因业务表不存在而失败）。仓库**没有**可从零建库的完整基线脚本（见根 README「准备数据库」）：`ry_20231130.sql` 只有 RuoYi 系统表，`meditrust-chain.sql` 是历史导出、不能用来初始化；业务表结构以维护者提供的当前库备份 `meditrust_backup_*.sql` 为准（已被 gitignore）。已有可用 `meditrust` 库时，也可只导出其结构再导入到在线演示库（不复制业务数据）：

   ```powershell
   $mysqldump = '<mysqldump.exe 完整路径>'; $mysql = '<mysql.exe 完整路径>'; $user = '<DB_USERNAME>'
   & $mysqldump -uroot -p --no-data --default-character-set=utf8mb4 meditrust > schema.sql
   & $mysql -uroot -p --default-character-set=utf8mb4 -e "CREATE DATABASE IF NOT EXISTS meditrust_online_demo CHARACTER SET utf8mb4"
   & $mysql -uroot -p --default-character-set=utf8mb4 meditrust_online_demo < schema.sql
   ```

   拿到的是表结构导出（`--no-data`），`CREATE TABLE` 语句本身不带库名，导入目标库即 `meditrust_online_demo`；`USE`/`-D` 等库选择参数以 `mysql.exe` 的 `--database=` 为准，不要依赖升级脚本里硬编码的 `USE meditrust;`。若用的是含 `USE meditrust;` 的完整备份文件，导入前先把该行删掉再导入在线库。表结构就绪后再用 `reset-online-demo.ps1` 灌入固定种子。Redis 本机 6379。
3. **本地 env**：复制 `env/online-demo.env.example` 为 `deploy/online-demo/.env`（或任意本地路径，用 `-EnvFile` 指定），填 DB/JWT/新 `MEDITRUST_SIGN_MASTER_KEY`（64 hex）与 `MEDITRUST_RECORD_KEY`、合约地址（V1，保持为 `ACTIVE_WRITE` 路由）、**新热账户的 MEDITRUST 加密 PEM 路径**（`FISCO_ACCOUNT_FILE_PATH`）与**热账户口令**（`FISCO_ACCOUNT_PASSWORD`，只放本地 env/密钥库，不入 git；不再使用明文 console `*_key_*.pem`，也绝不把 owner 私钥写进运行时 env）；`MEDITRUST_LOCAL_DEMO=true`、`MEDITRUST_EXPOSE_VERIFICATION_CODE=false`、`MEDITRUST_REGISTRATION_ENABLED=false`、`MEDITRUST_STARTUP_FAIL_FAST=true`。`SERVER_PORT=8085`。**不要提交**。
4. **构建**：
   - 后端：`cd HRIP_Backend_match && mvn -o -q -pl ruoyi-admin -am -DskipTests clean package` → `ruoyi-admin/target/ruoyi-admin.jar`。
   - 前端：`cd ruoyi-web-vue3-ts && npm run build:online-demo`（`vite build --mode online-demo`，读取 `.env.online-demo`：`VITE_ONLINE_DEMO=true`）。
5. **Nginx**：本机安装 Windows 版 nginx（示例 `D:\wt\medi\tools\nginx-1.28.0\nginx.exe`），脚本用 `-NginxExe` 或 `NGINX_EXE` 指定。无需手改仓库模板。
6. **隧道工具与 token**：
   - cpolar：`cpolar authtoken <免费 token>` 写入 `%USERPROFILE%\.cpolar\cpolar.yml`（或用 `-CpolarHome <含 .cpolar\cpolar.yml 的目录>` 指向已有配置）。
   - natapp（了解限制，**不是演示入口**）：从 natapp.cn 下载 `natapp.exe`，创建免费 Web 隧道并把隧道本地端口设为 `127.0.0.1:8088`，把 authtoken 写入本地 ini，用 `-NatappExe <exe> -NatappConfig <ini>` 指定。**免费版是 HTTP-only（无 TLS），官方 HTTPS 需付费 VIP_1+，不满足本演示公网入口的 HTTPS-only 要求，不得用于演示账号登录或发送凭证。** `tunnel-online-demo.ps1` 正常模式会拒绝并终止其 `http://` 隧道（exit 1），也不写 `public-url.txt`。仅当显式传 `-AllowInsecureHttpLabOnly` 才允许做无传输加密的本地实验诊断：URL 写到 `.runtime/public-url-lab-only.txt`，不得加入共享演示 CORS，不使用演示账号或真实数据。主通道始终是 cpolar Free HTTPS。

## 4. 启动 / 停止 / 隧道 / 重置（Windows PowerShell）

```powershell
cd deploy/online-demo

# 一键启动：链(若未运行)+后端+Nginx+cpolar Free HTTPS 隧道（只映射 127.0.0.1:8088）
./scripts/start-online-demo.ps1 -EnvFile <本地env> -NginxExe <nginx.exe> -CpolarExe <cpolar.exe> [-CpolarHome <dir>]
# 打印：public URL: https://<随机>.r8.cpolar.top，写入 .runtime/public-url.txt 并探测公网入口。

# 把该 HTTPS origin 加入本地 env 的 MEDITRUST_CORS_ALLOWED_ORIGINS（逗号分隔），再仅重启后端：
# （-SkipTunnel 复用已开的隧道；否则会因已有 cpolar 进程而被拒绝）
./scripts/start-online-demo.ps1 -EnvFile <本地env> -NginxExe <nginx.exe> -Force -SkipChain -SkipNginx -SkipTunnel

# 只做本地演练：本地栈照常起来，但不打开公网入口
./scripts/start-online-demo.ps1 -EnvFile <本地env> -NginxExe <nginx.exe> -SkipTunnel

# 单独重开隧道（URL 变化/隧道掉线时；只在已停止旧隧道后使用，或直接 stop 后重新一键启动）：
./scripts/tunnel-online-demo.ps1 -Provider cpolar -CpolarExe <cpolar.exe> [-CpolarHome <dir>]

# natapp Free 是 HTTP-only，不是受支持的演示入口：正常模式会拒绝 http URL 并退出（exit 1）。
# 仅实验诊断可显式使用 -AllowInsecureHttpLabOnly；它不加密、不写 public-url.txt、不得用于演示账号登录。

# 手动重置链下数据到固定初始状态（先输入 RESET 确认；不碰链）
./scripts/reset-online-demo.ps1 -EnvFile <本地env> -MysqlExe <mysql.exe>

# 关闭公网窗口（停隧道、Nginx、后端；MySQL/Redis 保留；加 -IncludeChain 一并停 WSL 链）
./scripts/stop-online-demo.ps1 [-IncludeChain]
```

说明：
- `start-online-demo.ps1` 读 env 文件但不打印其中的值；自动从仓库模板生成 `.runtime/nginx.local.conf` 并 `nginx -t`；后端日志 `.runtime/backend.log`，Nginx 日志 `.runtime/nginx-access.log`/`nginx-error.log`。默认在一次调用里完成 WSL 链（尽力）→ 后端 → Nginx → 隧道并打印 public URL；任一已存在的后端/隧道进程仍按原规则拒绝，`-Force` 只重启本机项。
- 隧道参数由 `start-online-demo.ps1` 传给 `tunnel-online-demo.ps1`：`-TunnelProvider`（默认 `cpolar`）、`-CpolarExe`/`-CpolarHome`、`-TunnelTimeoutSeconds`（默认 45）。脚本**不会**自动改 env；首次打印公开 URL 后仍需人工把该 HTTPS origin 写入 `MEDITRUST_CORS_ALLOWED_ORIGINS`，再用 `-Force -SkipChain -SkipNginx -SkipTunnel` 仅重启后端。
- `tunnel-online-demo.ps1` 会先探测本地入口必须 200 才开隧道；cpolar 是 GUI 程序，URL 从它的 stdout（`-log=stdout`）或本地 4040 页面解析；找不到 URL 会杀掉自己启动的隧道并报错，不会打印假地址。若隧道拿到 `http://` URL 且未显式传 `-AllowInsecureHttpLabOnly`，脚本会终止该隧道并报 HTTPS-only 错误，不会写入 `public-url.txt`。
- 隧道是随机域名：**每次重启隧道 URL 都会变**，必须同步更新 `MEDITRUST_CORS_ALLOWED_ORIGINS` 并重启后端，否则浏览器跨源请求会 403 Invalid CORS request。
- **实测结果（2026-12-21 21:22）**：cpolar Free 主通道已实测（HTTPS 公网入口、三账号登录、CORS、真实存证与验真）。**natapp Free 的 HTTP-only 实验记录仅作 lab-only 反例保留（21:18，无传输加密）**：当时在显式 HTTP 实验条件下记录过首页/登录页 200、三演示账号登录成功，900001 验真通过、900002 走通更新→完成→签署→上链存证→验真 true。该 HTTP 入口与 spec #92 的 HTTPS-only 公网入口要求冲突，**不是合规演示入口、不计入验收通过项，也不得再用于演示账号登录**；详述见 `chain/verification-record.md` #96。
- **natapp 免费版的硬限制**：免费版只发 HTTP（443 连不上，无传输加密；官方 HTTPS 要付费 VIP_1+）；本地端口在 natapp 账号控制台配置（历史上临时用过 `127.0.0.1:80` 后已撤回，控制台端点应设 `127.0.0.1:8088`）。正常演示请使用 cpolar HTTPS。仅做显式 `-AllowInsecureHttpLabOnly` 的本地诊断时，脚本只写 `.runtime/public-url-lab-only.txt`，不把它当作演示 URL/CORS origin。
- 2026-12-21 实测也确认：公网探测 8085/3306/6379/20200/30300/8545 均不可达；杀掉 natapp 后公网返回 `Tunnel … not found`（HTTP 404），本地入口仍 200；随后恢复 cpolar 主通道并以新随机 URL 复验通过。该断隧道观察为历史 lab-only 记录。

## 5. 演示窗口开关时机

- **演示前 10~15 分钟**：启动 MySQL/Redis（本机服务）→ 一条命令 `start-online-demo.ps1`（启动链+后端+Nginx+cpolar 隧道并打印 HTTPS public URL）→ 把该 HTTPS origin 写入 `MEDITRUST_CORS_ALLOWED_ORIGINS` → 用 `start-online-demo.ps1 -Force -SkipChain -SkipNginx -SkipTunnel` 仅重启后端 → 按第 6 节清单逐项核对 → 把公网 HTTPS URL 发给演示对象。
- **演示中**：保持本机不休眠、cpolar 窗口不关。cpolar 免费随机域名可能重连/变化：若公网 502/超时，先 `stop-online-demo.ps1` 后重新执行一键 `start-online-demo.ps1`，再用新 HTTPS URL 更新 CORS 并仅重启后端（`-SkipTunnel`）。
- **演示后立即**：`stop-online-demo.ps1`（停隧道=公网立即不可达，再停 Nginx/后端）；需要彻底关链加 `-IncludeChain`。之后可选跑 `reset-online-demo.ps1` 让下一位演示者从固定初始状态开始。
- **重置后的口径**：数据库回到固定初始（record 900001 = COMPLETED、本地种子标记 evidence 在列表和验真中都按 PENDING 投影、不带出 txHash 等占位字段，不显示为真实存证）；**链上旧交易仍在**（旧 tx 不删不改）。再次走 签署→存证 时，如果内容哈希与历史完全相同，合约按 key（recordId+versionNo+contentHash）幂等返回旧存证，后端从 `EvidenceStored` 事件回填真实 txHash/blockNumber（返回 `链上已存在该版本存证（幂等返回）`，仍是一项真实链上回执）；改了内容（如新增/修改诊断）则产生新 key 与新交易。
- **一句话免费云主机备选**：如果本机演示窗口无法保证开机在线，可把同一套 Nginx+后端+MySQL+Redis 搬到一个免费试用额度的云主机上（需注意试用期与备案要求，详见 `docs/research/online-demo-hosting-options.md`），本 RUNBOOK 不展开。

## 6. 上线检查清单（每次演示前人工核对，结果记入 issue 评论）

- [ ] `http://127.0.0.1:8088/` 200，页面为在线演示构建（登录页显示演示提示与三个演示账号，无注册链接）。
- [ ] 公网 `https://<随机>.r8.cpolar.top/` 200，`/login` 200；静态 JS 带 gzip。
- [ ] 三个演示账号均可经公网登录：demo_patient（患者）、demo_doctor（医生）、demo_admin（管理员）；管理后台不再因缺 admin 角色被拒，demo_admin 的 `/system/user/list`、`/system/role/list` 可访问（seed 已恢复 sys_menu 定义与 sys_role_menu 授权）。
- [ ] `/register`、`/sendCode`、`/forgetPassword` 返回 403「演示环境已关闭自助注册…」；前端 `/register`、`/forgot-password` 重定向 `/login`。
- [ ] 公网 `POST /prod-api/login` 带 Origin=公网 URL 成功（CORS 已包含该 origin）；不带的任意 origin 返回 403 Invalid CORS request。
- [ ] 公网探测 `8085/3306/6379/20200/30300/8545` 全部不可达（超时/拒绝），本机仍正常。
- [ ] 医生端：record 900001 初始 `COMPLETED`、`evidenceStatus=PENDING`（列表与验真响应都不显示本地种子标记为真实 tx，验真不带 txHash/blockNumber/contractAddress/evidenceTime）→ 签署 → 上链存证（真实 txHash/blockNumber）→ 验真 `trusted=true, hashMatch=true, signatureValid=true, chainReceipt=true`。
- [ ] 链上 RPC `getTransactionReceipt(txHash)` 状态 `0x0`，合约地址为 deploy.env 中的新地址。
- [ ] 断链降级：`wsl ... stop_all.sh` 后页面仍可打开、可登录；验真返回 `trusted=false, chainReceipt=false` 且 `chainError` 非空，前端显示「链上服务不可用…」/「不可用」，绝不显示成功；此时上链存证返回 code 400「存证失败，可重试…」。
- [ ] 恢复链后（等约 10~15 秒 SDK 重连）重试存证成功并验真通过；旧交易仍在链上。
- [ ] 重置：`reset-online-demo.ps1` 后 DB 恢复固定初始（3 用户/3 角色含 admin、admin 的 15 条 sys_menu 定义 + 15 条 sys_role_menu 菜单授权、1 病历/1 本地标记 evidence/record 900001 COMPLETED）；重置后 demo_admin 仍可访问用户/角色列表；可再次签署→存证→验真通过；旧 tx 仍可在链上查到。
- [ ] 演示后 `stop-online-demo.ps1` 已执行，公网 URL 不再可达。

**2026-12-21 本机实测结果**：cpolar HTTPS 主通道的登录/CORS/真实存证/验真与断链降级已实测；**natapp Free 的 HTTP-only 历史实验仅作 lab-only 记录，不作为合规演示通道或通过项**。评审修复后的测试/构建/脚本校验见 `chain/verification-record.md` 末节。当前公网地址以 `.runtime/public-url.txt` 为准（仅在 HTTPS 隧道成功时写入）。

## 7. 断链降级口径（页面与接口）

- 链节点停掉后：后端仍可启动（启动自检不连链；FISCO SDK 懒连接），页面/登录/病历查看不受影响。
- `GET /prod-api/verifyMedicalRecord?recordId=…` 返回 HTTP 200 + `code:200`，但 `hashMatch`/`signatureValid` 仍可为 true，`chainReceipt:false`、`trusted:false`、`chainError` 为真实错误串（如 `sendRequestToGroup to 1 failed … group exists`）。**trusted=false 即未通过，绝不显示成功**。
- 前端验真弹窗：`verifyResult.chainError` 存在时标题为「链上服务不可用，无法完成链上回执校验」，并显示红色告警「链上服务不可用，无法查询回执：<chainError>」，链上回执 tag 显示「不可用」（不是「不通过」也不是「通过」）。患者端与医生端一致。
- `POST /prod-api/evidenceMedicalRecord` 在链不可用时返回 `code:400`「存证失败，可重试：…」，evidence 状态 `FAILED`，本地回执字段被清空（不会残留旧 tx/旧合约），页面提示失败可重试，不显示成功。
- 链恢复后 SDK 需约 10~15 秒重连；期间重试可能仍返回 -5000 连接错误，稍等再试即可。
- 本地种子标记不会在列表、管理员元数据或验真响应里被当作真实回执：`MedicalRecordEvidence.isRealChainReceipt()` 要求 status=EVIDENCED、txHash 以 0x 开头且不等于 `MedicalRecordEvidence.SEED_TX_HASH`、合约地址非空且不等于 `SEED_CONTRACT_ADDRESS`。`EvidenceReceiptProjection` 统一投影：列表只对真实回执放 txHash/blockNumber/evidenceTime；验真只对真实回执放 txHash/blockNumber/contractAddress/evidenceTime/evidenceStatus/failReason，非真实回执一律 `PENDING`（FAILED 可保留 FAILED/failReason）且不带任何回执字段，绝不返回 EVIDENCED 占位。重新签署或存证失败都用 `clearReceipt()` 一次清空四个旧回执字段。

## 8. 重置步骤（只重置链下，不碰链）

1. 演示者确认可以丢弃当前在线演示数据（链上交易不会也不能删除）。
2. `./scripts/reset-online-demo.ps1 -EnvFile <本地env> -MysqlExe <mysql.exe>`，输入 `RESET`。脚本只接受库名含 `demo` 的库；执行 `seed-online-demo.sql`：清空在线演示业务表与演示账号，插入固定 3 账号、3 角色（patient/doctor/admin 并绑定）、**admin 的 15 条 sys_menu 定义 + 15 条 sys_role_menu 授权（菜单 1 系统管理、100 用户管理、101 角色管理 + 1000–1011 用户/角色按钮权限，与 `sql/upgrade_t4_admin_menu.sql` 的 admin 骨架一致；演示库 sys_menu 可能为空，只插 sys_role_menu 不会产生权限，所以定义也由 seed 恢复）**、1 医院/科室、1 预约、1 病历（900001，`COMPLETED`，v1 快照，哈希 `4dfa04e4…`）、1 条本地标记 evidence（tx `demo-local-seed-not-onchain`，block 0，contract `demo-local-seed`），医生签名密钥字段清空（下次签署时按当前 master key 重新生成）。
3. 重置后 API 列表与验真响应里 900001 都显示 `evidenceStatus=PENDING`、不带 `txHash`/`blockNumber`/`contractAddress`/`evidenceTime`、`canSign=true`（种子标记不被当作真实存证）；demo_admin 能访问 `/system/user/list` 与 `/system/role/list`（管理员菜单授权已恢复）。
4. 重新走「签署 → 上链存证 → 验真」：若哈希与旧链记录相同，合约幂等返回已有存证并由事件回填真实 tx（见第 5 节）；若修改了内容则产生新交易。
5. 链上旧交易保留不动：`curl` RPC `getTransactionReceipt` 仍可查旧 tx（例如 2026-12-21 实测的 `0xd5f95e…` block `0xc`、`0xcfc850…` block `0xd` 等）。

## 9. 故障排查

| 现象 | 原因 | 处理 |
|---|---|---|
| 浏览器 `403 Invalid CORS request` | 当前公网 origin 不在 `MEDITRUST_CORS_ALLOWED_ORIGINS`（隧道重启换了随机域名） | 把新 HTTPS URL 加入本地 env，`start-online-demo.ps1 -Force -SkipChain -SkipNginx -SkipTunnel` 仅重启后端 |
| 公网 502 / 超时 | 隧道进程在但本地 Nginx/后端没起，或隧道掉线 | `Invoke-WebRequest http://127.0.0.1:8088/` 检查本地；`stop-online-demo.ps1` 后重新一键 `start-online-demo.ps1`；cpolar 日志 `.runtime/cpolar.log` |
| `tunnel-online-demo.ps1` 拒绝 http URL 或 natapp 打不开 | natapp Free 只有 HTTP（官方 HTTPS 需付费 VIP_1+）；正常模式按 HTTPS-only 拒绝并终止进程是预期行为，**不要把 HTTP origin 加入共享 CORS 或用于演示登录** | 演示改用 cpolar HTTPS。仅 lab 诊断可显式 `-AllowInsecureHttpLabOnly`（写 `public-url-lab-only.txt`，不用演示账号/凭证）；此时 502 才检查控制台隧道本地端口是否为 `127.0.0.1:8088` |
| `start-online-demo.ps1` 报 backend health failed | env 缺项/DB 未起/端口被占 | 看 `.runtime/backend.log` 启动自检输出；确认 MySQL 3306、Redis 6379、`SERVER_PORT` |
| 启动自检报 `localDemoMode`/`exposeVerificationCode` 错误 | 公开演示不能暴露验证码 | `MEDITRUST_EXPOSE_VERIFICATION_CODE=false`、`MEDITRUST_LOCAL_DEMO=true` |
| `tunnel-online-demo.ps1` 报 `no public URL found` | cpolar 无 authtoken / 网络到 cpolar 服务超时 | `cpolar authtoken <token>` 或用 `-CpolarHome` 指向含 `.cpolar\cpolar.yml` 的目录；看 `.runtime/cpolar.log` |
| `reset-online-demo.ps1` 报 `env var missing` 或拒绝库名 | env 缺 DB_URL 等，或库名不含 demo | 修正本地 env；脚本拒绝非 demo 库 |
| 重置后第一次签署/存证失败 | 链未启动或 SDK 尚未重连 | `start-online-demo.ps1` 等 RPC 8555 返回 blockNumber 后再试；刚恢复链等 10~15 秒 |
| 存证返回「链上已存在该版本存证（幂等返回）」但想产生新 tx | 重置后内容哈希与链上旧存证相同，合约幂等 | 正常：这是真实旧 tx 回填；要新 tx 就修改病历内容（新增/修改诊断）再走完整流程 |
| 验真 `trusted=false` 且 `chainError` 非空 | 链节点不可用 | 这是预期降级；等链恢复后重验 |
| 存证 `FAILED` 后本地 tx 字段为空 | 失败路径会清空旧回执 | 预期；链恢复后重试即可 |
| 管理后台进不去，或 `/system/user/list`、`/system/role/list` 403 | 旧种子缺 admin 角色，或缺 admin 的 sys_menu 定义 / sys_role_menu 授权 | 用当前 `seed-online-demo.sql` 重置（含 role admin、绑定、15 条 sys_menu 定义及 15 条 sys_role_menu 授权） |
| 端口被占 | 旧进程未停 | `stop-online-demo.ps1`（pid 记录在 `.runtime/`）或 `taskkill` 对应 pid |

## 10. 安全边界

- 隧道只指向 `127.0.0.1:8088`（Nginx）；不要把 cpolar/natapp 指向 8085/3306/6379/20200/30300/8545。
- **公网入口只允许 HTTPS**：主通道是 cpolar Free HTTPS。natapp Free 无传输加密（HTTP-only 是厂商限制，官方 HTTPS 需付费 VIP_1+），不是应急备用，不得用于演示账号登录或发送凭证；脚本默认拒绝其 http URL。仅显式 `-AllowInsecureHttpLabOnly` 的 lab 诊断例外，使用虚构数据且绝不使用演示账号，URL 只写 `public-url-lab-only.txt`，不加入共享 CORS。不要向任何 HTTP 入口发送密码、验证码、JWT 或真实患者数据。
- CORS 只列明确的本地与当前公网 origin，不带 `*`，不保留 5173 开发源。
- 所有密钥/证书/authtoken/本地 env 均不入库（`.gitignore` 已覆盖 `.env`、`*.pem`、`*.key`、`*.crt`、`.runtime/`、`nodes/`、`sdk/`）。
- 演示数据全部虚构；不要导入真实患者数据。
- `MEDITRUST_LOCAL_DEMO=true` 只用于本机脚本化 smoke（验证码从本地 Redis 读取）；对公网用户仍需正常算术验证码登录。
