# Online-demo 链与真实存证验证记录（#92）

最后确认：2026-12-21 22:02（Asia/Shanghai；评审修复后的验证见末节）。本文件记录 #93、#94、#95、#96、#97 的实测与评审修复；2026-12-18 初次记录里的旧合约 `0xe235…`、旧部署账户 `0xc161…`、旧路径与「#94 未完成」均已被本记录取代。

## #93 新建演示链并部署 MedicalEvidence

- WSL2 Ubuntu，FISCO-BCOS **2.9.1**（Build 20220922 08:57:35，Git `83a87ad749475c0edcc6d5ce2dabd328a36d3bae`），Chain Id 1。原 8545 节点未动；演示链使用独立端口。
- 本地目录 `$HOME/meditrust-demo-chain`，**single-1 单节点** 成功（无 fallback）：节点 `$HOME/meditrust-demo-chain/nodes/127.0.0.1/node0`。端口 P2P 30310 / Channel 20210 / JSON-RPC `127.0.0.1:8555`（group 1）。节点配置、证书、私钥都只在本地 WSL，不入库。
- 用 `chain/rebuild-demo-chain.sh` 重建；`chain/deploy-evidence-contract.sh` 复制本地 console、生成全新账户、部署项目源 `MedicalEvidence.sol` 并写本地 `deploy.env`。部署账户是全新本地账户 `0xbc4cba3f58a2bf623675ae567e5f8fd1a81dcc02`，私钥只在 WSL 本地。
- **最终合约**：`0xfd1dc8cc0ecc4cfc357ee8b2158272142813b006`。部署 tx `0x57622aeb1d532fb4d0da47bd1ad105991216153435f3b38f47ea14597daae169`，block `0x1`，`status=0x0`，gasUsed `0x1021ff`，`contractAddress` 一致；部署时间 2026-12-20 16:22:50 +08:00。
- 21:22 再查 RPC `getBlockNumber` 为 `0xe`。两笔存证交易的 `getTransactionReceipt`：tx1 block `0xc` / status `0x0` / gasUsed `0x69f60`；tx2 block `0xe` / status `0x0` / gasUsed `0x664c8`；存证 tx 的 `to` 与部署回执的 `contractAddress` 都是上面最终合约。
- 旧数据已不再使用：旧合约 `0xe235b365…`、旧部署账户 `0xc161…` 仅存在于本文件历史版本，不再出现在任何当前配置或最终验证中。

## #94 演示专用密钥 + 医生签署 → 真实上链 → 验真

- 运行 env 在仓库外（`D:\wt\medi\online-demo.env.bat`，gitignore/未提交）；后端用新合约地址、新本地 SDK 证书、新本地账户 pem、随机 `MEDITRUST_SIGN_MASTER_KEY`/`MEDITRUST_RECORD_KEY`、隔离库 `meditrust_online_demo`。没有把任何真实密钥、token、私钥或 pem 写入仓库/本记录。
- 后端本地 8085，Nginx 统一入口 `127.0.0.1:8088`，在线演示构建（`VITE_ONLINE_DEMO=true`）。
- 最终记录 **900001（v1）**：医生签署 → `EVIDENCED` → 验真通过。`contentHash=d7398866c7ae8bfeff246d56b9ba07eded1a803be10b95efa0df8ef997887ba3`，`txHash=0xd5f95e28e235a6e0c36a3baeebabb5db64d6397c4c26ed29d68643d08142b9f1`，block `0xc`，evidenceTime 1797854771，contract `0xfd1dc8cc…`；验真 `trusted=true, hashMatch=true, signatureValid=true, chainReceipt=true`。
- 最终记录 **900002（v3）**：从 DRAFT v1 起步完整走通 update→complete→sign→evidence→verify；`contentHash=7b404e6050cde3a7edb33a906491cf2bb98bf1e001d6e84dbf84d04e09584eed`，`txHash=0x683ab2e8d4f0a087a151f4d4b5ef5cdefe3ecb42b517fc05a1607045af069ef2`，block `0xe`，evidenceTime 1797859139，canonicalVersion 2、templateVersion `outpatient-v1`；验真同上四项全 true。
- 两份记录均由 2026-12-21 21:22 的 cpolar HTTPS 公网入口复验通过。（21:18 的 natapp HTTP 登录/验真实验仅是无加密 lab-only 历史记录，见 #96；它不是合规入口，不计入验收。）
- 固定种子里的 `demo-local-seed-not-onchain` / `demo-local-seed` 只是本地标记，`isRealChainReceipt()` 要求 EVIDENCED 且 txHash/合约地址都是真实链上值。**评审发现：21:22 前的实测只覆盖了列表投影，旧 `verifyMedicalRecord` 仍回显种子 txHash/block/contract/evidenceStatus。** 修复后列表、管理员元数据与验真都经 `EvidenceReceiptProjection`：seed 占位投影为 `PENDING`，不带出 txHash/blockNumber/contractAddress/evidenceTime，也不返回 EVIDENCED；由新增单测（`EvidenceReceiptProjectionTest`、`T3EvidenceFlowTest.verifyDoesNotExposeSeedPlaceholderReceipt`）回归。

## #95 Nginx 统一入口与 CORS

- Windows Nginx 1.28.0 监听 `127.0.0.1:8088`，`/` 托管在线演示 SPA（`dist` 生产构建），`/prod-api/` 反代后端 8085；内部 8085/MySQL/Redis/链端口不对外暴露。
- 21:22 公网 `/` 200、458 bytes、title「云链·医问」；`/login` 200。`/register`、`/sendCode`、`/forgetPassword` 的演示 403 与前端路由重定向已按 #95 核对；构建里没有注册链接。
- 三个演示账号经公网入口登录均 code 200：`demo_patient`（患者）、`demo_doctor`（医生）、`demo_admin`（管理员，role admin 已修）。
- CORS 白名单只列本地与当前公网 origin（逗号分隔，无 `*`、无旧 5173 源）。对 `Origin: https://5d19b514.r8.cpolar.top` 的 `/prod-api/captchaImage` 回显 `Access-Control-Allow-Origin` 与 `allow-credentials:true`；任意未列 Origin 返回 403 Invalid CORS request；Nginx 同源转发时 Host 与 Origin 相同，Spring 不额外回显 ACAO，属正常同源。
- 链降级验证走同一 Nginx 入口：见下节 #97。

## #96 公网穿透（cpolar HTTPS 主；natapp HTTP-only 仅 lab-only 历史实验）与安全

- **cpolar 主通道（HTTPS）**：当前 `https://5d19b514.r8.cpolar.top`（随机 URL 会变，以 `deploy/online-demo/.runtime/public-url.txt` 为准；旧 `86d7b5f` 已失效）。21:22 验证首页 200、CORS 回显、三账号登录 code 200、900001/900002 验真全 true、900002 EVIDENCED v3。经它完整走过真实签署/存证/验真；关掉隧道后公网立即不可达，本地 8088 仍正常。
- **natapp 免费通道（HTTP-only，仅 lab-only 历史实验，不是演示入口）**：21:18 在无传输加密的 HTTP 实验条件下访问过 `http://yc862df8.natappfree.cc`，记录到首页/登录页 200 title 云链·医问，三演示账号登录成功、900001 验真通过；900002 DRAFT v1→v2→COMPLETED v3→SIGNED→EVIDENCED v3（tx `0x683a…` block `0xe`）→验真 true。**该 HTTP-only 登录测试与 spec #92 的公网入口 HTTPS-only 要求冲突，是已发现的反例，只保留为诚实的历史 lab-only 记录（虚构数据），不计入验收通过项；不得再作为演示账号登录通道或「应急备用」。** 厂商限制：免费 natapp 只有 HTTP，443 连不上，官方 HTTPS 要付费 VIP_1+。主通道始终是 cpolar HTTPS。
- natapp 账号控制台的隧道本地端口决定连通性：当时临时用控制台里的 `127.0.0.1:80`（Nginx 临时多听 80 后已撤回，最终只监听 `127.0.0.1:8088`）；控制台端点应设 `127.0.0.1:8088`。**评审修复后 `tunnel-online-demo.ps1` 正常模式对 `http://` URL 拒绝并终止该隧道（exit 1）、不写 `public-url.txt`；** 仅显式 `-AllowInsecureHttpLabOnly` 才放行无传输加密的本地实验诊断，URL 只写 `.runtime/public-url-lab-only.txt`，不得加入共享演示 CORS、不得发送演示账号凭证或真实数据。
- **断隧道**：杀掉 natapp 进程后，公网 URL 返回 HTTP 404 `Tunnel yc862df8.natappfree.cc not found`，本地 8088 仍 200；不会把 404 错判成成功。随后停止 natapp 并恢复 cpolar 主通道，以新随机 URL 重新加入 CORS、重启后端并复验通过。
- **安全探测**：对公网域名 TCP 探测 8085/3306/6379/20200/30300/8545 全部连接失败（拒绝/不可达；不是成功）；Nginx 只暴露 8088。公网域名 DNS 有多个 A 记录；运行期实际监听 3306、6379、8085 均为本地/回环用途（8085 经 Nginx 反代），不直连公网。隧道/nginx/后端配置均只有 8088 经隧道。
- 隧道脚本 `scripts/tunnel-online-demo.ps1`：cpolar 参数 `-log=stdout` 解析 URL；natapp 用 `-config=<ini> -log=stdout -loglevel=INFO` 匹配 URL 后按 HTTPS-only 拒绝（仅显式 `-AllowInsecureHttpLabOnly` 放行的不是演示入口）；都不打印 authtoken。手动 token/ini 都放仓库外；脚本/模板只给占位。

## #97 断链降级、恢复、种子重置与演示窗口

- 20:49 停 WSL 链后走 Nginx：首页/登录正常；`GET verifyMedicalRecord?recordId=900001` 仍 code 200 且 hashMatch/signatureValid=true，但 `chainReceipt=false, trusted=false, chainError` 非空（`sendRequestToGroup to 1 failed for select peers to send message failed, please make sure that the group exists.`）；前端标题「链上服务不可用，无法完成链上回执校验」并显示红色告警、链回执 tag「不可用」，不显示成功（医生/患者端一致）。
- 链停时 `POST evidenceMedicalRecord` 返回 code 400「存证失败，可重试：chain tx failed status=-5000:asyncSendMessageToGroup to group 1 failed, please check the connections.」；evidenceStatus FAILED、本地 tx 字段清空，页面提示失败可重试。恢复链后重试成功，验真 trusted=true/hashMatch=true/signatureValid=true/chainReceipt=true；旧 tx 仍在链上。20:24 一轮还验证过恢复后的幂等返回：`idempotent=true`、tx `0xd5f95e…` block `0xc`。
- `reset-online-demo.ps1` 只重置链下（库名必须含 demo）：3 用户→3 角色（含 admin 绑定）→1 医院/科室→1 预约→1 病历 900001（COMPLETED，v1，本地 seed marker），重置后 API 为 PENDING、txHash 空、canSign=true；不删链上旧 tx。链下重置后重新签署→存证→验真通过（见 #94）。**评审发现旧 seed 只建角色/绑定、没有 admin 的 sys_role_menu 授权，导致 `/system/user/list`、`/system/role/list` 403；只补 15 条 sys_role_menu 后实测仍 403，因为演示库的 sys_menu 原本为空（role_menu 行关联不到权限标识）。最终 seed 清空并重建与 `sql/ry_20231130.sql` 一致的 15 条 sys_menu 定义（1/100/101 + 1000–1011，含 system:user:list、system:role:list 等 perms），再恢复 15 条 sys_role_menu 授权（同 `sql/upgrade_t4_admin_menu.sql` 的 admin 骨架）；重置后经本地回环入口实测 demo_admin 重新登录成功、两个列表接口均 code=200。**
- RUNBOOK 已写：演示前 10~15 分钟启动/核对流程、演示中保活与随机 URL 变化处置、断链降级口径、恢复等待 10~15 秒、演示后停隧道先断公网、种子重置与旧 tx 保留。评审修复后：**一条 `start-online-demo.ps1` 命令默认完成本地栈+cpolar HTTPS 隧道并打印 public URL**（`-SkipTunnel` 仅本地）；首次打印 URL 后仍要把 HTTPS origin 写入 CORS，再用 `-Force -SkipChain -SkipNginx -SkipTunnel` 重启后端。natapp Free HTTP-only 的限制、默认拒绝 http URL 与显式 lab-only 选项已写入；不再把 HTTP 当演示备用通道。

## 评审修复前自动化基线（2026-12-21 21:32，同一提交前工作树）

- 后端：`mvn -o -q test`（HRIP_Backend_match）exit 0；Surefire 汇总 **172 tests, 0 failures, 0 errors, 0 skipped**（26 个测试类）。首次全量发现旧 `T7RecordMetadataTest` 没有填真实 receipt 的 contractAddress 而被新规则降为 PENDING；已为该旧 fixture 补上非 seed 合约地址，再跑全量通过。
- 前端：`npm run build:online-demo`（内含 `vue-tsc --noEmit`）exit 0，2139 modules transformed；`npm test` exit 0（仓库当前无前端测试文件，`--passWithNoTests`）。
- `deploy/online-demo/scripts/*.ps1` 4 个脚本经 PowerShell Parser 全部语法通过；`git diff --check` 无空白错误。

## 评审修复后自动化与本地实测（2026-12-21 21:55）

- 后端：`mvn -o -q test`（`HRIP_Backend_match`）exit 0；Surefire 28 个测试类 **182 tests, 0 failures, 0 errors, 0 skipped**（较 172 基线新增 10 项：`OnlineDemoAccessGateTest` 3、`EvidenceReceiptProjectionTest` 4、`MedicalRecordEvidenceTest` clearReceipt 1、`T3EvidenceFlowTest` 验真不透出 seed 占位 1、`ResourcesConfigCorsTest` 1）。
- 前端：`npm run build:online-demo` exit 0（内含 `vue-tsc --noEmit`，2141 modules transformed）。
- `deploy/online-demo/scripts/*.ps1` 4 个脚本 PowerShell Parser 通过；`git diff --check` exit 0。
- **本地回环 live 检查**（只用 `http://127.0.0.1:8088`，未向公网 HTTP 发送凭证）：修复后的 `reset-online-demo.ps1` exit 0，结果 `admin_menu_definitions=15, admin_menu_grants=15`；随后 demo_admin 重新登录 code 200，`GET /prod-api/system/user/list` 与 `/prod-api/system/role/list` 均 `code=200, total=3`，确认不再 403。重置只动链下、未触碰链；cpolar HTTPS 主隧道与本地入口仍为 HTTP 200。
- **评审修复后重启 live 复验（2026-12-21 22:01，最终 jar 从 84bef01 重新打包）**：新后端通过 `start-online-demo.ps1` 启动（`-SkipChain -SkipNginx -SkipTunnel` 保留已运行的链/Nginx/cpolar），本地入口 200、cpolar 公网 HTTPS 首页 200。重置后的 900001 初始列表为 COMPLETED v1 / PENDING 且 tx 为空；`verifyMedicalRecord` 返回 `trusted=false, hashMatch=false, signatureValid=true, chainReceipt=false, evidenceStatus=PENDING, chainStatus=NOT_FOUND`，不带 txHash/blockNumber/contractAddress/evidenceTime 等回执字段（`chainContractAddress` 为当前合约网络查询结果，不是 receipt）。随后经本地 Nginx：sign code 200、hash `d7398866…`；evidence code 200 `idempotent=true` 复用旧 tx `0xd5f95e28…` block `0xc` contract `0xfd1dc8cc…`；verify `trusted=true, hashMatch=true, signatureValid=true, chainReceipt=true`。证明重置后重新签署仍复用并保留链上旧 tx，且 seed 占位不再回显。
- 同一 live 复验：`/prod-api/sendCode`、`/prod-api/register`、`/prod-api/forgetPassword` 均为 HTTP 200 的业务 `code=403`（演示自助入口关闭）；demo_admin 经本地 Nginx `GET /prod-api/system/user/list` 与 `/prod-api/system/role/list` 均 `code=200, total=3, rows=3`；允许 Origin `https://5d19b514.r8.cpolar.top` 在 `/prod-api/captchaImage` 获得 ACAO 回显与 `allow-credentials:true`，`http://evil.example` 返回 403 且无 ACAO。
- 对应证据（仓库外）：`D:\wt\medi\postreview-seed-verify-20261221-220148.json`、`sign-900001-r3.json`、`evidence-900001-r3.json`、`verify-900001-r3.json`。

## 可复核的本地证据文件（仓库外，均 2026-12-21）

- `D:\wt\medi\final-chainback-verify.json`、`final-chaindown-verify.json`（20:49/20:50）
- `D:\wt\medi\cpolar-final-check-20261221-212222.json`（21:22 最终 cpolar 核验）
- `D:\wt\medi\natapp-public-e2e-20261221-211853.json`、`natapp-tunneldown-evidence.json`、`natapp-security-probe-20261221-211926.json`（21:18~21:20）
- `D:\wt\medi\chaindown-evidence-900001.json`、`chaindown-verify-900001.json`、`retry-evidence-900001.json`、`retry-verify-900001.json`（20:24 一轮）
- `D:\wt\medi\final-public-e2e-20261221-204742.json`（20:47 cpolar 旧 URL 一轮）

隐私：以上证据只出现虚构演示账号/病历、公开 tx 哈希和合约地址；不含 jwt、密码、验证码、私钥或隧道 token。
