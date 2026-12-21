# 0 元在线演示：托管方案调研笔记

> 研究笔记 · 2026-12-21 · 对应 Spec #92「0 元在线演示」（#93/#94/#95/#96）。
> 范围：托管选型、免费隧道与链节点的官方条款、约束、风险和缓解。条款核验日 2026-12-21；免费套餐随时可能调整，演示当天以官网为准，官方页面无法核实的数字标 **待核验**。

## 0. 结论（先看这里）

| 项 | 结论 |
|---|---|
| 主方案 | **本机全栈 + cpolar Free**：nginx 只监听 `127.0.0.1:8088`，cpolar 只把这一端口映射为随机公网地址（HTTP/HTTPS 地址由后台生成） |
| 备用 | **本机全栈 + natapp Free**：同一 nginx 入口，换隧道客户端即可；免费隧道 1M 带宽、2G/月 |
| 链 | 本地新建 **FISCO-BCOS 2.9.1 单节点单群组**，只跑演示合约；官方最低配置 1 核 1.5GHz / 1GB 内存 |
| 不选 | 付费云主机/VPS（违背 0 预算）；免费云主机试用不作主方案（备案、到期、数据合规；见 §5） |
| 第一性原理 | 演示只需要「外部能打开本机页面、能走通真实存证」：**本地全栈 + 免费隧道 = 0 元，数据不出本机，不迁移上云**。免费隧道的随机域名、限速、无 SLA 对「有明确时间窗的演示」可接受，用流程和降级提示兜底 |

## 1. 方案对比

| 方案 | 成本 | 数据位置 | 公网入口 | 结论 |
|---|---|---|---|---|
| A. 本地全栈 + cpolar Free | 0 | 本机（MySQL/Redis/链节点/密钥全本地） | 随机二级域名，HTTPS，1Mbps | **主方案** |
| B. 本地全栈 + natapp Free | 0 | 同上 | 随机域名，1M 带宽，2G/月 | **备用**（主隧道不可用时切换） |
| C. 云主机免费试用 | 0（期内） | 第三方云 | 需公网 IP/备案 | **仅备选**：试用到期/超额计费、备案、数据合规均不适合做主方案；不迁移现有栈 |
| D. 付费云主机/VPS | >0 | 第三方云 | 固定 | 否决：非 0 预算；且要重做部署 |

**为什么是「本地全栈 + 免费隧道」**：本系统是 Spring Boot + MySQL/Redis + Vue dist + FISCO-BCOS，本机已能跑通；上云要重新买资源、迁移数据、配置安全组与域名备案，既花钱又引入数据出域。隧道只解决「让评审从公网打开本机 8088」这一件事，不改变架构。

## 2. cpolar Free 官方条款与约束

核验页面：定价页 [S1]、文档 [S2]、服务条款 [S3]（2026-12-21）。

| 项目 | 官方条款（cpolar Free） | 对演示的含义 |
|---|---|---|
| 价格 | 永久免费 [S1] | 0 元 |
| 带宽 | **1Mbps** [S1] | 静态资源已 gzip（nginx 配置）；只做轻量演示，并发人数上限待实测 |
| 流量 | 定价页总说明：「所有套餐均附带 21 天退款保证，且不限制流量」[S1]；是否存在合理使用/限速细则 **待核验** | 不能把「不限流量」当作可放视频/大文件；演示只传页面与 JSON |
| 公网地址 | 随机 URL 二级域名、随机 TCP 端口 [S1]；免费套餐域名类型只能选「随机域名」[S2]；文档：「使用免费套餐所生成的公网地址为随机临时地址，其24小时内会发生变化」[S2]；文档示例创建成功后同时给出 http 与 https 地址 [S2] | **把 URL 当一次性资源**：每次启动后复制实际地址；是否「每次重启必变」官方未承诺，按会变处理；CORS 填 HTTPS origin |
| 固定地址 | 保留二级子域名需基础套餐或以上；自定义域名需专业套餐或以上 [S2] | 不升级付费套餐，接受随机地址 |
| 隧道能力 | HTTP / TCP 隧道；**1 个在线 cpolar 进程，4 个隧道/进程** [S1]；FAQ：1 个在线进程 = 一个邮箱账号同时在一台电脑/服务器上装客户端 [S1] | 演示只开 1 条 HTTP 隧道；同一账号不要在两台机器同时跑 |
| 认证 | 必须配置 authtoken：注册后从后台复制，「cpolar authtoken <TOKEN>」[S2]；token 属敏感凭据 | token 只放本地环境/本机配置，**不进仓库**；泄露即到后台重置 |
| 映射范围 | 本地地址填 `127.0.0.1:8088`（nginx）；**只映射 8088** | 不映射 8085/3306/6379/20210/8555/30310；详见 §6 |
| SLA | 条款 5.1：服务「按现状」「按可用」提供，「不作任何明示或暗示的保证，包括但不限于对服务的可用性、稳定性和安全性的保证」；5.2 不可抗力（网络故障等）不担责；5.3 赔偿上限为索赔前 12 个月已付费用 [S3] | 免费无 SLA；演示必须有「隧道挂了」的预案与话术 |
| 限流 | 定价页 FAQ：限制隧道端点的**入站连接数**（不是请求数）；HTTP 超限返回 429，TCP/TLS 超限直接断开；keep-alive 可减少连接数；**Free 的具体连接数阈值官方页面未给出，待核验** [S1] | 前端不要狂刷轮询；页面加载合并请求；遇到 429/断连按「暂不可用」处理 |

**关键点**：cpolar 只做「公网 → 本机 8088」的入口，不改数据流向；本机仍需保持联网，且 nginx、后端、MySQL/Redis、链进程全部在线。

## 3. natapp Free 官方条款（备用）

核验页面：官网首页 [S4]、FAQ [S5]、新手教程 [S6]、config.ini [S7]、服务协议 [S8]（2026-12-21）。

| 项目 | 官方条款（natapp 免费隧道） | 对演示的含义 |
|---|---|---|
| 价格 | 免费隧道（注册用户）**永久免费** [S4] | 0 元 |
| 带宽/流量 | **1M 带宽**、**流量 2G/月** [S4] | 月流量有硬上限；只在主隧道不可用时短时启用；「1M」单位口径以官网为准（通常按 Mbps 理解，待核验） |
| 地址 | 随机域名 / 随机 TCP、UDP 端口；**不定时强制更换域名/端口** [S4] | 比 cpolar 更不可预期：每次演示前都重新确认地址 |
| 隧道类型 | http、tcp、udp 全隧道穿透；自定义本地端口 [S4]；首页「HTTPS 全支持」列在付费 VIP 隧道下，**免费隧道是否原生提供 HTTPS 待核验** [S4] | 若免费隧道只有 http，则 CORS 允许的 origin 是 `http://...`，页面为明文传输，演示账号/数据必须是虚构 |
| 认证 | 需要 authtoken：后台「购买隧道」选免费隧道后，在「我的隧道」复制 authtoken [S6]；客户端 `config.ini` 的 `[default] authtoken=` 或 `natapp -authtoken=...` [S7] | token 只存本机，不入库；与 cpolar token 分开保存 |
| 实名 | FAQ：TCP/UDP 隧道仅需手机号实名；**Web(HTTP) 隧道需人脸识别验证**（支持支付宝扫码）[S5] | 开通 HTTP 隧道前需账号本人完成认证，提前准备 |
| SLA | FAQ：「我们为国内 VIP 隧道提供 99.9% 的服务等级协议 (SLA) 承诺」[S5]；首页「国内 VIP 隧道 SLA 99.9%」[S4] | **免费隧道没有 SLA 承诺**；不要引用 99.9% |
| 条款变动 | 服务协议：有权随时调整收费政策；不可抗力含黑客攻击、网络故障、域名解析故障等；开发者自行承担使用风险 [S8] | 免费政策可能变，演示前复查；不依赖单一隧道 |

**与主隧道的关系**：natapp 是同一台机器、同一个 `127.0.0.1:8088` 的第二条入口。主用 cpolar；只有当 cpolar 不可用（或需要验证备用入口）时再起 natapp，不同时对外发布两个地址，避免 CORS 与「到底看哪个链接」的混乱。

## 4. FISCO-BCOS 2.9.x 单节点：最小硬件与「为什么单节点就够」

### 4.1 官方硬件要求（单群组单节点）

来源：FISCO-BCOS 2.9.0 文档「硬件要求」[S9]；现行 latest 文档同表 [S10]；「简介」中的生产参考配置 [S11]。

| 配置 | 最低配置 | 推荐配置 |
|---|---|---|
| CPU | 1.5GHz | 2.4GHz |
| 核心 | 1 核 | 8 核 |
| 内存 | 1GB | 8GB |
| 带宽 | 1Mb | 10Mb |

- 官方原话：「下表是单群组单节点推荐的配置，节点耗费资源与群组个数呈线性关系」[S9]；支持 x86_64 与 aarch64；文档列出的操作系统含 CentOS 7.2+、Ubuntu 16.04+、macOS 10.14+、麒麟 V10、deepin [S9]。
- 所以 **1 核 1.5GHz / 1GB 是官方最低，8 核 2.4GHz / 8GB 是官方推荐（生产向），不是演示的硬门槛**。不要写成「至少 8 核 8G」。
- 本仓库实测（不是官方要求）：#93 在开发机 WSL2 Ubuntu 上用现有 `fisco-bcos` **2.9.1** 单节点跑通，进程 RSS 约 30MB；演示目录约 231MB（含二进制副本与生成物）[verification-record.md](../../deploy/online-demo/chain/verification-record.md)。开发机是 7.6GiB 内存，整机资源需求还包含后端 JVM、MySQL、Redis、nginx，**整机最低配置待核验**（按本机现状即可）。

### 4.2 为什么单节点足够（仅限演示）

1. **演示要证明的是「真实上链、可验真」**，不是高可用/拜占庭容错。单节点同样出块、执行合约并返回真实回执：#93 实测 `getBlockNumber` 0x0→0x1，`MedicalEvidence` 部署交易 receipt `status 0x0`（成功）[verification-record.md](../../deploy/online-demo/chain/verification-record.md)。
2. **少节点 = 少资源、少端口、少故障面**：不需要在演示笔记本上起 4 个节点，也不用额外机器；0 元预算下没有第二台主机。
3. **单节点是单点，但演示窗口可接受**：节点/链进程挂掉时演示同样会失败，因此与隧道断连一样纳入「不可用就明说」的降级策略（§6），不承诺 7×24。
4. **生产不适用**：联盟链的容错（如 PBFT 类共识需要多节点）和高可用不在本演示范围；官方 8 核 8GB 推荐配置是生产/压力参考 [S9][S10]。
5. **每次演示新建链**：不用历史链、不重用旧证书/私钥/账户；#93 重建脚本生成全新节点证书、SDK 证书、部署账户与 `MedicalEvidence` 地址 [verification-record.md](../../deploy/online-demo/chain/verification-record.md)。链上只放演示用虚构数据与存证摘要，真实医疗数据不上链、不上公网（见 [medical-data-compliance.md](./medical-data-compliance.md)）。
6. **端口仅本机**：演示链 P2P 30310、Channel 20210、JSON-RPC `127.0.0.1:8555`；后端经 `127.0.0.1:20210` 连链 [verification-record.md](../../deploy/online-demo/chain/verification-record.md) [online-demo.env.example](../../deploy/online-demo/env/online-demo.env.example)。

## 5. 为什么免费云主机试用 / 免费云套餐不作主方案

免费云主机看似「也能 0 元」，但作为本 spec 的主方案有三个硬伤。**第一，备案**：在境内提供非经营性互联网信息服务应当依法履行备案手续，未经备案不得从事；办法明确覆盖「通过互联网域名访问」和「仅能通过互联网 IP 地址访问」的网站 [S12 第五条]，且医疗保健类信息服务如按有关规定应经主管部门审核同意，备案时还须提交主管部门审核同意的文件 [S12 第十一条]。临时试用机/临时公网 IP 通常不具备可备案的主体、域名与接入条件（具体云厂商试用实例的备案政策 **待核验**）。**第二，期限与费用**：阿里云免费试用仅面向完成实名认证的产品新用户，同一类产品只能领一次，时长/规格/规则随时可能变动；到期或超额要按标准资费付费，需自行续费或关停，否则可能产生额外费用与数据损失 [S13][S14]。**第三，数据合规与迁移成本**：试用机是第三方云资源，真实医疗数据不能放上去，演示只能用虚构数据；还要重新部署 Spring Boot/MySQL/Redis/链、做安全组与清理，与本 spec「本地全栈、数据不出本机、不迁移上云」相悖。因此：**免费云主机试用只作为备选兜底（例如隧道全部不可用时再评估），不作主方案**。

## 6. 风险与缓解

| 风险 | 现象 | 缓解（落到操作/验收） |
|---|---|---|
| 隧道断开/到期/限流 | 公网地址打不开、429、TCP 被断开、请求超时 | 前端与验收脚本把网络失败/超时/5xx 显示为「服务暂不可用，请稍后重试」，**不得显示成功/已存证**；不缓存旧的成功结果冒充本次成功；演示人同时在场，准备 natapp 备用与重新出地址流程 |
| 随机 URL 变化 | cpolar 官方：免费地址 24 小时内会变化 [S2]；natapp：不定时强制更换域名/端口 [S4] | 每次（重）启隧道后复制实际公网 origin（含 scheme 和端口，若有），更新 `MEDITRUST_CORS_ALLOWED_ORIGINS`，**重启后端**使配置生效；env 示例要求必须包含当前隧道 HTTPS origin，且因 `credentials` 开启禁止 `*` [online-demo.env.example](../../deploy/online-demo/env/online-demo.env.example)；启动演示前用新地址实测登录/首页/一个只读接口 |
| CORS 失败 | 页面能开但接口被浏览器拦截 | 正常访问走 nginx 同源 `/prod-api/` 反代到 8085，减少跨域；仍按 env 示例把隧道 origin 加入白名单并重启后端；natapp 若为 http origin 则填 `http://` |
| 暴露内部端口 | 数据库/链 RPC 被公网访问 | nginx 仅 `listen 127.0.0.1:8088` [meditrust-online-demo.conf](../../deploy/online-demo/nginx/meditrust-online-demo.conf)；cpolar/natapp 的本地地址**只填 8088**；不映射 8085 后端、3306 MySQL、6379 Redis、20210 Channel、30310 P2P、8555 JSON-RPC（nginx 注释里的 20200/30300/8545 是旧 local-demo 端口，在线演示链实际用 30310/20210/8555） |
| 演示窗口外被访问 | 随机地址被扫、被陌生人访问 | **仅演示窗口开放**：开演前起隧道，结束立即停止隧道与（按需）nginx/后端；不承诺 24×7；演示账号用虚构数据、演示后清理/改密；`MEDITRUST_EXPOSE_VERIFICATION_CODE=false`、`MEDITRUST_LOCAL_DEMO=true` 只用于本地演练，不公网暴露验证码 [online-demo.env.example](../../deploy/online-demo/env/online-demo.env.example) |
| 密钥/证书泄露 | authtoken、链私钥、数据库密码进 git 或截图 | 全部放本机 env/本地目录，不进仓库、不写进文档与演示 PPT；`deploy/online-demo/.env*` 已 gitignore；隧道 token 泄露就重置；链上只用新生成的演示账户与链 [verification-record.md](../../deploy/online-demo/chain/verification-record.md) |
| 带宽/流量不够 | cpolar 1Mbps 或 natapp 2G/月 用尽 → 慢或断 | 只演示文字/表单/回执页；不加载大图/视频；静态资源已 gzip；控制并发；natapp 备用只在必要时启用；流量用尽不充值 |
| 误买付费服务 | 弹窗引导升级基础/专业/VIP | **硬约束：不购买任何付费套餐/资源**；cpolar 保留域名（基础版）、natapp VIP（固定域名）一律不选；也不自动续费任何云试用 |
| 免费政策变动 | 限速、配额、实名要求变化 | 演示当天复查 [S1][S4]；条款以官网为准；变化时按本表降级到备用或改为本机演示 |

## 7. 待核验清单（演示前复查）

- cpolar Free：连接数限流的具体数值；「不限制流量」的完整规则/合理使用政策；当前是否仍为永久免费 [S1]。
- natapp Free：免费隧道是否提供 HTTPS、是否可同时开多个隧道、限速细节；「1M 带宽」单位口径 [S4][S5]。
- 备案：云厂商试用实例是否允许备案、临时域名/IP 是否合规 [S12]。
- 整机最低配置：官方只给节点配置，整机（后端 JVM + MySQL + Redis + nginx + 链）最低需求需实测；本机演示容量/并发上限待实测。
- FISCO-BCOS 2.9.1 与 2.9.0 文档的差异：硬件表未发现差异 [S9][S10]；实际以 2.9.1 实测为准 [verification-record.md](../../deploy/online-demo/chain/verification-record.md)。

## Sources

- [S1] cpolar 定价页：https://www.cpolar.com/pricing
- [S2] cpolar 文档（安装、token 认证、创建隧道、二级子域名）：https://www.cpolar.com/docs
- [S3] cpolar 服务条款：https://www.cpolar.com/tos
- [S4] natapp 官网（套餐与免费隧道）：https://natapp.cn/
- [S5] natapp FAQ（实名、SLA）：https://natapp.cn/article/faq
- [S6] natapp 新手指南（authtoken）：https://natapp.cn/article/natapp_newbie
- [S7] natapp config.ini 说明：https://natapp.cn/article/config_ini
- [S8] natapp 服务协议：https://natapp.cn/article/serviceagreement
- [S9] FISCO-BCOS 2.9.0 硬件要求：https://fisco-bcos-documentation.readthedocs.io/zh-cn/release-2.9.0/docs/manual/hardware_requirements.html
- [S10] FISCO-BCOS latest 硬件要求：https://fisco-bcos-documentation.readthedocs.io/zh-cn/latest/docs/manual/hardware_requirements.html
- [S11] FISCO-BCOS 简介：https://fisco-bcos-documentation.readthedocs.io/zh-cn/latest/docs/introduction.html
- [S12] 工业和信息化部《非经营性互联网信息服务备案管理办法》：https://www.miit.gov.cn/gyhxxhb/jgsj/cyzcyfgs/bmgz/xxtxl/art/2024/art_84a0cfa0ebd049bbbe751dca9a008e56.html
- [S13] 阿里云免费试用权益申请与使用规则：https://help.aliyun.com/zh/user-center/product-overview/learn-about-free-trials
- [S14] 阿里云免费试用常见问题：https://help.aliyun.com/zh/user-center/support/freetier-instances-manual-q-a

**仓库内证据（只读引用）**：[verification-record.md](../../deploy/online-demo/chain/verification-record.md)（#93 单节点链与真实交易验证）、[meditrust-online-demo.conf](../../deploy/online-demo/nginx/meditrust-online-demo.conf)（nginx 仅监听 127.0.0.1:8088）、[online-demo.env.example](../../deploy/online-demo/env/online-demo.env.example)（CORS 与演示安全开关）、[medical-data-compliance.md](./medical-data-compliance.md)（数据合规）。
