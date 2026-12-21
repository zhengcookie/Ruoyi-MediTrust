# MediTrust 零元在线演示 RUNBOOK（issue #92）

> 本文件只覆盖**在线演示**（本机全栈 + 免费隧道，只暴露 Nginx 入口）。离线演示步骤见 `deploy/local-demo/RUNBOOK.md`（不要修改该目录）。
> 所有演示数据均为虚构；密码、密钥、证书、authtoken 只放本机，不入 git。

## 1. 它是什么

- **拓扑**：公网浏览器 → 免费隧道（cpolar Free，随机 HTTPS 域名）→ `127.0.0.1:8088` Nginx → `/prod-api/` 反代 `127.0.0.1:8085` Spring Boot → MySQL `meditrust_online_demo`（3306）与 Redis（6379，仅本机）；后端另连 WSL 内 FISCO-BCOS 2.9.1 单节点（channel 20210 / RPC 8555）。
- **只暴露 Nginx 一个端口**：8085 / 3306 / 6379 / 20200 / 30300 / 8545 / 8555 都只在本机监听，不映射、不转发。
- **0 元**：本机已装的 MySQL/Redis/Java/Node + WSL 内的 FISCO 单节点 + 免费隧道（cpolar Free 主通道；natapp 免费备用）。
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
  scripts/start-online-demo.ps1    启动：WSL 链（尽力）→ 后端 → Nginx
  scripts/stop-online-demo.ps1     停止：隧道 → Nginx → 后端（可 -IncludeChain 停链）
  scripts/tunnel-online-demo.ps1   隧道：cpolar HTTPS 主 / natapp HTTP 应急备，原样打印隧道 URL
  scripts/reset-online-demo.ps1    手动重置链下数据（不碰链）
  chain/rebuild-demo-chain.sh      重建本地 WSL 演示链（单节点优先）
  chain/deploy-evidence-contract.sh 部署新合约并写 deploy.env
  chain/verification-record.md     链与存证实测记录
  RUNBOOK.md                       本文件
docs/research/online-demo-hosting-options.md  免费隧道/托管调研与官方链接
```

运行期文件（pid、日志、生成的 nginx 配置、tunnel URL）都在 `deploy/online-demo/.runtime/`，已 gitignore。

## 3. 一次性准备

1. **WSL 演示链**：按 `chain/verification-record.md` 执行 `rebuild-demo-chain.sh` 与 `deploy-evidence-contract.sh`（需要 WSL Ubuntu 已装 FISCO-BCOS 2.9.1 二进制与 build_chain.sh；可用 `FISCO_BIN`/`BUILD_CHAIN`/`CONSOLE_REF` 覆盖路径）。产物：`$HOME/meditrust-demo-chain/status.env`（rpc 8555 / channel 20210 / p2p 30310）与 `deploy.env`（新合约地址、部署交易、新账户）。
2. **MySQL**：建库 `meditrust_online_demo`（utf8mb4），用 `reset-online-demo.ps1` 灌入固定种子。Redis 本机 6379。
3. **本地 env**：复制 `env/online-demo.env.example` 为 `deploy/online-demo/.env`（或任意本地路径，用 `-EnvFile` 指定），填 DB/JWT/新 `MEDITRUST_SIGN_MASTER_KEY`（64 hex）与 `MEDITRUST_RECORD_KEY`、合约地址、账户 pem 路径；`MEDITRUST_LOCAL_DEMO=true`、`MEDITRUST_EXPOSE_VERIFICATION_CODE=false`、`MEDITRUST_REGISTRATION_ENABLED=false`、`MEDITRUST_STARTUP_FAIL_FAST=true`。`SERVER_PORT=8085`。**不要提交**。
4. **构建**：
   - 后端：`cd HRIP_Backend_match && mvn -o -q -pl ruoyi-admin -am -DskipTests clean package` → `ruoyi-admin/target/ruoyi-admin.jar`。
   - 前端：`cd ruoyi-web-vue3-ts && npm run build:online-demo`（`vite build --mode online-demo`，读取 `.env.online-demo`：`VITE_ONLINE_DEMO=true`）。
5. **Nginx**：本机安装 Windows 版 nginx（示例 `D:\wt\medi\tools\nginx-1.28.0\nginx.exe`），脚本用 `-NginxExe` 或 `NGINX_EXE` 指定。无需手改仓库模板。
6. **隧道工具与 token**：
   - cpolar：`cpolar authtoken <免费 token>` 写入 `%USERPROFILE%\.cpolar\cpolar.yml`（或用 `-CpolarHome <含 .cpolar\cpolar.yml 的目录>` 指向已有配置）。
   - natapp（应急备用）：从 natapp.cn 下载 `natapp.exe`，创建免费 Web 隧道并把**隧道本地端口设为 `127.0.0.1:8088`**，把 authtoken 写入本地 ini，`-NatappExe <exe> -NatappConfig <ini>`。**natapp 免费版是 HTTP-only（无 TLS）；官方 HTTPS 需付费 VIP_1+**，只能作虚构演示数据的应急备用，主通道仍用 cpolar HTTPS。

## 4. 启动 / 停止 / 隧道 / 重置（Windows PowerShell）

```powershell
cd deploy/online-demo

# 启动链(若未运行)+后端+Nginx 本地入口（不打开公网）
./scripts/start-online-demo.ps1 -EnvFile <本地env> -NginxExe <nginx.exe>

# 打开主隧道 cpolar Free（只映射 127.0.0.1:8088），打印并探测公网 HTTPS URL
./scripts/tunnel-online-demo.ps1 -Provider cpolar -CpolarExe <cpolar.exe> [-CpolarHome <dir>]
# 打印：public URL: https://<随机>.r8.cpolar.top  并写入 .runtime/public-url.txt

# 把该 HTTPS origin 加入本地 env 的 MEDITRUST_CORS_ALLOWED_ORIGINS（逗号分隔），再重启后端：
./scripts/start-online-demo.ps1 -EnvFile <本地env> -NginxExe <nginx.exe> -Force -SkipChain -SkipNginx

# 备用隧道 natapp（先停掉 cpolar 隧道或另开窗口；一个时刻只演示一条）。
# 免费 natapp 是 HTTP-only（无 TLS），只作虚构演示数据的应急备用；先确认控制台里的隧道本地端口是 127.0.0.1:8088：
./scripts/tunnel-online-demo.ps1 -Provider natapp -NatappExe <natapp.exe> -NatappConfig <natapp.ini>
# 脚本会原样打印 http://<id>.natappfree.cc 并提示无传输加密。把该 origin 原样加入 MEDITRUST_CORS_ALLOWED_ORIGINS 并重启后端（-Force -SkipChain -SkipNginx）

# 手动重置链下数据到固定初始状态（先输入 RESET 确认；不碰链）
./scripts/reset-online-demo.ps1 -EnvFile <本地env> -MysqlExe <mysql.exe>

# 关闭公网窗口（停隧道、Nginx、后端；MySQL/Redis 保留；加 -IncludeChain 一并停 WSL 链）
./scripts/stop-online-demo.ps1 [-IncludeChain]
```

说明：
- `start-online-demo.ps1` 读 env 文件但不打印其中的值；自动从仓库模板生成 `.runtime/nginx.local.conf` 并 `nginx -t`；后端日志 `.runtime/backend.log`，Nginx 日志 `.runtime/nginx-access.log`/`nginx-error.log`。
- 重复启动会拒绝并提示已运行的 pid；`-Force` 会先停旧的再起（Nginx 为 reload）。
- `tunnel-online-demo.ps1` 会先探测本地入口必须 200 才开隧道；cpolar 是 GUI 程序，URL 从它的 stdout（`-log=stdout`）或本地 4040 页面解析；找不到 URL 会杀掉自己启动的隧道并报错，不会打印假地址。
- 隧道是随机域名：**每次重启隧道 URL 都会变**，必须同步更新 `MEDITRUST_CORS_ALLOWED_ORIGINS` 并重启后端，否则浏览器跨源请求会 403 Invalid CORS request。
- **实测结果（2026-12-21 21:22）**：cpolar Free 主通道已实测（HTTPS 公网入口、三账号登录、CORS、真实存证与验真）。natapp 免费备用通道也已实机验证：公网 HTTP 首页/登录页 200、三演示账号登录成功，900001 验真通过；另用 900002 走通更新→完成→签署→上链存证（v3，tx 0x683a…，block 0xe）→验真 trusted=true。细节和 tx 见 `chain/verification-record.md`。
- **natapp 的两条硬限制**：免费版只发 HTTP（443 连不上，无传输加密；官方 HTTPS 要付费 VIP_1+），只能当虚构数据的应急备用；它的本地端口在 natapp 账号控制台配置。本次实测临时用了控制台里的 `127.0.0.1:80`（让 Nginx 临时多听 80 后已撤回，最终只监听 `127.0.0.1:8088`）；下次启用备用通道前请把 natapp 控制台的隧道本地端口改成 `127.0.0.1:8088`，否则会 502。
- 2026-12-21 实测也确认：公网探测 8085/3306/6379/20200/30300/8545 均不可达；杀掉 natapp 后公网返回 `Tunnel … not found`（HTTP 404），本地入口仍 200；随后恢复 cpolar 主通道并以新随机 URL 复验通过。

## 5. 演示窗口开关时机

- **演示前 10~15 分钟**：启动 MySQL/Redis（本机服务）→ `start-online-demo.ps1` → `tunnel-online-demo.ps1` → 把打印的 HTTPS origin 写入 CORS → 重启后端 → 按第 6 节清单逐项核对 → 把公网 URL 发给演示对象。
- **演示中**：保持本机不休眠、cpolar 窗口不关。cpolar 免费随机域名可能重连/变化：若公网 502/超时，重跑 `tunnel-online-demo.ps1`（先 `stop-online-demo.ps1` 或仅结束旧隧道），用新 URL 更新 CORS 并重启后端。
- **演示后立即**：`stop-online-demo.ps1`（停隧道=公网立即不可达，再停 Nginx/后端）；需要彻底关链加 `-IncludeChain`。之后可选跑 `reset-online-demo.ps1` 让下一位演示者从固定初始状态开始。
- **重置后的口径**：数据库回到固定初始（record 900001 = COMPLETED、本地种子标记 evidence 被当作 PENDING、不显示为真实存证）；**链上旧交易仍在**（旧 tx 不删不改）。再次走 签署→存证 时，如果内容哈希与历史完全相同，合约按 key（recordId+versionNo+contentHash）幂等返回旧存证，后端从 `EvidenceStored` 事件回填真实 txHash/blockNumber（返回 `链上已存在该版本存证（幂等返回）`，仍是一项真实链上回执）；改了内容（如新增/修改诊断）则产生新 key 与新交易。
- **一句话免费云主机备选**：如果本机演示窗口无法保证开机在线，可把同一套 Nginx+后端+MySQL+Redis 搬到一个免费试用额度的云主机上（需注意试用期与备案要求，详见 `docs/research/online-demo-hosting-options.md`），本 RUNBOOK 不展开。

## 6. 上线检查清单（每次演示前人工核对，结果记入 issue 评论）

- [ ] `http://127.0.0.1:8088/` 200，页面为在线演示构建（登录页显示演示提示与三个演示账号，无注册链接）。
- [ ] 公网 `https://<随机>.r8.cpolar.top/` 200，`/login` 200；静态 JS 带 gzip。
- [ ] 三个演示账号均可经公网登录：demo_patient（患者）、demo_doctor（医生）、demo_admin（管理员）；管理后台不再因缺 admin 角色被拒。
- [ ] `/register`、`/sendCode`、`/forgetPassword` 返回 403「演示环境已关闭自助注册…」；前端 `/register`、`/forgot-password` 重定向 `/login`。
- [ ] 公网 `POST /prod-api/login` 带 Origin=公网 URL 成功（CORS 已包含该 origin）；不带的任意 origin 返回 403 Invalid CORS request。
- [ ] 公网探测 `8085/3306/6379/20200/30300/8545` 全部不可达（超时/拒绝），本机仍正常。
- [ ] 医生端：record 900001 初始 `COMPLETED`、`evidenceStatus=PENDING`（本地种子标记不显示为真实 tx）→ 签署 → 上链存证（真实 txHash/blockNumber）→ 验真 `trusted=true, hashMatch=true, signatureValid=true, chainReceipt=true`。
- [ ] 链上 RPC `getTransactionReceipt(txHash)` 状态 `0x0`，合约地址为 deploy.env 中的新地址。
- [ ] 断链降级：`wsl ... stop_all.sh` 后页面仍可打开、可登录；验真返回 `trusted=false, chainReceipt=false` 且 `chainError` 非空，前端显示「链上服务不可用…」/「不可用」，绝不显示成功；此时上链存证返回 code 400「存证失败，可重试…」。
- [ ] 恢复链后（等约 10~15 秒 SDK 重连）重试存证成功并验真通过；旧交易仍在链上。
- [ ] 重置：`reset-online-demo.ps1` 后 DB 恢复固定初始（3 用户/3 角色含 admin/1 病历/1 本地标记 evidence/record 900001 COMPLETED）；重置后可再次签署→存证→验真通过；旧 tx 仍可在链上查到。
- [ ] 演示后 `stop-online-demo.ps1` 已执行，公网 URL 不再可达。

**2026-12-21 本机实测结果**：以上条目（含 natapp 备用通道）均已实测通过，细节与 tx 哈希见 `chain/verification-record.md` 及 issue #92 各票评论。当前公网地址以 `.runtime/public-url.txt` 为准；natapp 免费为 HTTP-only，只作应急备用，下次用前把控制台隧道本地端口改为 8088。

## 7. 断链降级口径（页面与接口）

- 链节点停掉后：后端仍可启动（启动自检不连链；FISCO SDK 懒连接），页面/登录/病历查看不受影响。
- `GET /prod-api/verifyMedicalRecord?recordId=…` 返回 HTTP 200 + `code:200`，但 `hashMatch`/`signatureValid` 仍可为 true，`chainReceipt:false`、`trusted:false`、`chainError` 为真实错误串（如 `sendRequestToGroup to 1 failed … group exists`）。**trusted=false 即未通过，绝不显示成功**。
- 前端验真弹窗：`verifyResult.chainError` 存在时标题为「链上服务不可用，无法完成链上回执校验」，并显示红色告警「链上服务不可用，无法查询回执：<chainError>」，链上回执 tag 显示「不可用」（不是「不通过」也不是「通过」）。患者端与医生端一致。
- `POST /prod-api/evidenceMedicalRecord` 在链不可用时返回 `code:400`「存证失败，可重试：…」，evidence 状态 `FAILED`，本地回执字段被清空（不会残留旧 tx/旧合约），页面提示失败可重试，不显示成功。
- 链恢复后 SDK 需约 10~15 秒重连；期间重试可能仍返回 -5000 连接错误，稍等再试即可。
- 验真/存证接口若因链故障失败，不会把任何本地种子标记当作真实存证：`isRealChainReceipt()` 要求 status=EVIDENCED、txHash 以 0x 开头且不等于 `demo-local-seed-not-onchain`、合约地址不等于 `demo-local-seed`。

## 8. 重置步骤（只重置链下，不碰链）

1. 演示者确认可以丢弃当前在线演示数据（链上交易不会也不能删除）。
2. `./scripts/reset-online-demo.ps1 -EnvFile <本地env> -MysqlExe <mysql.exe>`，输入 `RESET`。脚本只接受库名含 `demo` 的库；执行 `seed-online-demo.sql`：清空在线演示业务表与演示账号，插入固定 3 账号、3 角色（patient/doctor/admin 并绑定）、1 医院/科室、1 预约、1 病历（900001，`COMPLETED`，v1 快照，哈希 `4dfa04e4…`）、1 条本地标记 evidence（tx `demo-local-seed-not-onchain`，block 0，contract `demo-local-seed`），医生签名密钥字段清空（下次签署时按当前 master key 重新生成）。
3. 重置后 API 列表里 900001 显示 `evidenceStatus=PENDING`、`txHash` 为空、`canSign=true`（种子标记不被当作真实存证）。
4. 重新走「签署 → 上链存证 → 验真」：若哈希与旧链记录相同，合约幂等返回已有存证并由事件回填真实 tx（见第 5 节）；若修改了内容则产生新交易。
5. 链上旧交易保留不动：`curl` RPC `getTransactionReceipt` 仍可查旧 tx（例如 2026-12-21 实测的 `0xd5f95e…` block `0xc`、`0xcfc850…` block `0xd` 等）。

## 9. 故障排查

| 现象 | 原因 | 处理 |
|---|---|---|
| 浏览器 `403 Invalid CORS request` | 当前公网 origin 不在 `MEDITRUST_CORS_ALLOWED_ORIGINS`（隧道重启换了随机域名） | 把新 URL 加入本地 env，`start-online-demo.ps1 -Force -SkipChain -SkipNginx` 重启后端 |
| 公网 502 / 超时 | 隧道进程在但本地 Nginx/后端没起，或隧道掉线 | `Invoke-WebRequest http://127.0.0.1:8088/` 检查本地；`stop-online-demo.ps1` 后重新 start+tunnel；cpolar 日志 `.runtime/cpolar.log` |
| natapp 公网 502 / 打不开 | 控制台隧道本地端口不是 8088，或误把 HTTP-only 当成 HTTPS | 到 natapp 控制台把隧道本地端口改成 `127.0.0.1:8088`；用脚本打印的 `http://…natappfree.cc` 原样加 CORS；仅用于虚构演示数据 |
| `start-online-demo.ps1` 报 backend health failed | env 缺项/DB 未起/端口被占 | 看 `.runtime/backend.log` 启动自检输出；确认 MySQL 3306、Redis 6379、`SERVER_PORT` |
| 启动自检报 `localDemoMode`/`exposeVerificationCode` 错误 | 公开演示不能暴露验证码 | `MEDITRUST_EXPOSE_VERIFICATION_CODE=false`、`MEDITRUST_LOCAL_DEMO=true` |
| `tunnel-online-demo.ps1` 报 `no public URL found` | cpolar 无 authtoken / 网络到 cpolar 服务超时 | `cpolar authtoken <token>` 或用 `-CpolarHome` 指向含 `.cpolar\cpolar.yml` 的目录；看 `.runtime/cpolar.log` |
| `reset-online-demo.ps1` 报 `env var missing` 或拒绝库名 | env 缺 DB_URL 等，或库名不含 demo | 修正本地 env；脚本拒绝非 demo 库 |
| 重置后第一次签署/存证失败 | 链未启动或 SDK 尚未重连 | `start-online-demo.ps1` 等 RPC 8555 返回 blockNumber 后再试；刚恢复链等 10~15 秒 |
| 存证返回「链上已存在该版本存证（幂等返回）」但想产生新 tx | 重置后内容哈希与链上旧存证相同，合约幂等 | 正常：这是真实旧 tx 回填；要新 tx 就修改病历内容（新增/修改诊断）再走完整流程 |
| 验真 `trusted=false` 且 `chainError` 非空 | 链节点不可用 | 这是预期降级；等链恢复后重验 |
| 存证 `FAILED` 后本地 tx 字段为空 | 失败路径会清空旧回执 | 预期；链恢复后重试即可 |
| 管理后台进不去 | 旧种子缺 admin 角色 | 用当前 `seed-online-demo.sql` 重置（含 role admin + 绑定） |
| 端口被占 | 旧进程未停 | `stop-online-demo.ps1`（pid 记录在 `.runtime/`）或 `taskkill` 对应 pid |

## 10. 安全边界

- 隧道只指向 `127.0.0.1:8088`（Nginx）；不要把 cpolar/natapp 指向 8085/3306/6379/20200/30300/8545。
- natapp Free 无传输加密（HTTP-only）；只在 cpolar HTTPS 不可用时临时用于虚构演示数据。主通道始终是 cpolar HTTPS，不要向备用通道发送任何真实患者数据。
- CORS 只列明确的本地与当前公网 origin，不带 `*`，不保留 5173 开发源。
- 所有密钥/证书/authtoken/本地 env 均不入库（`.gitignore` 已覆盖 `.env`、`*.pem`、`*.key`、`*.crt`、`.runtime/`、`nodes/`、`sdk/`）。
- 演示数据全部虚构；不要导入真实患者数据。
- `MEDITRUST_LOCAL_DEMO=true` 只用于本机脚本化 smoke（验证码从本地 Redis 读取）；对公网用户仍需正常算术验证码登录。
