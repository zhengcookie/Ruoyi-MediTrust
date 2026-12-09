# 本地大模型离线部署与医疗问答可行性

> 研究笔记 · 2026-12-09 · 对应地图 #2 / 票 #12「研究本地大模型离线部署与医疗问答可行性」
> 结论导向：先说做不做、做到什么程度，再给证据。所有关键结论后附一手来源 URL（官方文档 / 模型仓库 / 法规原文）。
> 调研环境实测：i5-12450H（8 核 12 线程）、16 GB 内存、NVIDIA RTX 3060 Laptop 6 GB（详见 §1.4）。

## 0. 结论先行

| # | 结论 | 含义 |
| --- | --- | --- |
| C1 | **做，但只做窄场景的"检索 + 引用 + 免责声明"辅助问答；不做通用聊天、不做诊断、不做处方。** | 技术可行性只在一档内成立，产品形态必须被合规框住（§4） |
| C2 | **6 GB 显存 + 16 GB 内存：7B 量化模型能跑，3B 才是"稳"的那一档。** 7B Q4 权重 4.7 GB，已占掉显存的大半，上下文一长就要往 CPU 溢出，速度断崖。 | 演示请用 3B 兜底，7B 只当"更好看"的备选（§1.2、§6） |
| C3 | **无独显 / 纯 CPU：不要做生成式对话**，改做"检索 + 模板化摘要"，或最多用 0.5B–1.5B 做润色。 | 否则现场演示会卡在"字一个一个往外蹦"（§6-C） |
| C4 | **引擎选 Ollama（首选）或 llama.cpp；vLLM 直接排除。** vLLM 官方要求 Linux + compute capability 7.0+，且为高吞吐预分配显存，与本场景（Windows 比赛机、6 GB、单用户）完全相反。 | 不要因为"vLLM 更快"而选它，那是批处理场景的快（§1.1） |
| C5 | **后端不要用 Spring AI。** 本仓库是 Spring Boot 2.5.15 + Java 1.8；Spring AI 官方文档标明 2.0.x 仅支持 Spring Boot 4.0/4.1。用 `RestTemplate`/`OkHttp` 直连 OpenAI 兼容端点即可，一套代码同时覆盖本地与云端。 | 少一个依赖、少一次踩版本坑（§5.1） |
| C6 | **离线分发包 ≈ 5–6 GB**（Ollama 安装包 + 一个 4.7 GB 的 7B Q4 模型）；用 llama.cpp 则是一个 exe + 一个 GGUF。 | U 盘/内网共享可分发，赛前必须预热（§2） |
| C7 | **防编造不靠"提示模型别胡说"，靠工程约束：检索为空则拒答 + 强制 JSON 引用字段 + 前端校验引用 ID。** | 有可实现的确定性手段（§3） |
| C8 | **合规是硬约束，不是加分项。** 《互联网诊疗监管细则（试行）》明文：AI 不得替代医师提供诊疗服务、严禁 AI 自动生成处方。 | 演示话术与 UI 文案都要按这条设计（§4） |
| C9 | **云端兜底最稳的路：DeepSeek 官方 API 或阿里云百炼 compatible-mode**，都是 OpenAI 兼容格式，只换 `base_url` + key + 模型名。 | 现场有网就走云端，本地只做"断网不崩"的降级（§5.2） |

**一句话给决策者**：本地离线医疗问答在 6 GB 显存上"演示得动"，但它的价值不在模型聪明，而在于**断网也能演示 + 数据不出院**。如果比赛现场有网，云端 API 是更好的演示路径；本地方案的正确定位是**兜底通道**，而不是主通道。

---

## 1. 本地推理：最低硬件要求与模型可用性

### 1.1 三个引擎的官方要求

| 引擎 | 官方最低要求 | 对本项目的判断 | 来源 |
| --- | --- | --- | --- |
| **Ollama** | NVIDIA GPU 需 compute capability **5.0+**、驱动 **550+**；CC 5.0–6.2 的老卡需驱动 570+。RTX 3060 在官方支持列表中（CC 8.6）。官方**未声明最低显存**——放不下的层会自动落到 CPU/系统内存。 | ✅ **首选**。Windows 安装包即可用，自带 OpenAI 兼容 API，零编译。 | [docs.ollama.com/gpu](https://docs.ollama.com/gpu) |
| **llama.cpp** | 官方定位"在广泛硬件上以最小配置获得 SOTA 性能"，纯 C/C++，GGUF 单文件权重，`llama serve` 提供 OpenAI 兼容 API（`/v1`）与内置 Web UI。 | ✅ **备选/离线分发最优**：一个二进制 + 一个 GGUF 文件即可拷走。 | [llama.cpp README](https://github.com/ggml-org/llama.cpp/blob/master/README.md) |
| **vLLM** | 官方安装要求：**OS: Linux**、GPU compute capability **7.0+**（V100/T4/RTX20xx/A100/L4/H100 等），预编译 CUDA 12.8 二进制。其官方 speed benchmark 在 **H20 96 GB** 上测、并以 batch size 1 + 最少 GPU 数评估。 | ❌ **排除**。Windows 比赛机不满足 OS 要求；预分配显存的调度方式不适合 6 GB 单用户；吞吐优势在本场景无意义。 | [docs.vllm.ai GPU 安装页](https://docs.vllm.ai/en/latest/getting_started/installation/gpu/) · [Qwen Speed Benchmark](https://qwen.readthedocs.io/en/latest/getting_started/speed_benchmark.html) |

### 1.2 中文模型的实际体积（Ollama 官方模型库标注值，可作为体积预算的一手依据）

**Qwen2.5**（默认 32K 上下文）：

| 标签 | 体积 | 标签 | 体积 |
| --- | --- | --- | --- |
| `qwen2.5:0.5b` | 398 MB | `qwen2.5:7b`（latest） | 4.7 GB |
| `qwen2.5:1.5b` | 986 MB | `qwen2.5:14b` | 9.0 GB |
| `qwen2.5:3b` | 1.9 GB | `qwen2.5:32b` | 20 GB |
| | | `qwen2.5:72b` | 47 GB |

来源：[ollama.com/library/qwen2.5](https://ollama.com/library/qwen2.5)。许可：除 3B、72B 外均为 **Apache 2.0**（3B/72B 为 Qwen 自有许可）。

**DeepSeek-R1 系列**（含蒸馏版）：

| 标签 | 体积 | 说明 |
| --- | --- | --- |
| `deepseek-r1:1.5b` | 1.1 GB | Distill-Qwen-1.5B |
| `deepseek-r1:7b` | 4.7 GB | Distill-Qwen-7B |
| `deepseek-r1:8b`（latest） | 5.2 GB | R1-0528-Qwen3-8B |
| `deepseek-r1:14b` | 9.0 GB | |
| `deepseek-r1:32b` / `:70b` / `:671b` | 20 GB / 43 GB / 404 GB | 671b 为完整 MoE，本场景不可行 |

来源：[ollama.com/library/deepseek-r1](https://ollama.com/library/deepseek-r1)。权重 **MIT** 许可，允许商用与蒸馏。
> 注意区分：可离线部署的只有**蒸馏小模型**（1.5B–70B）；真正让 DeepSeek 出名的 671B 版本需要 404 GB 权重，与"6 GB 显存"完全无关。

### 1.3 决定"能不能用"的不是权重，是上下文与 KV 缓存

Ollama 文档给出了三个直接影响 6 GB 显存的关键参数（[docs.ollama.com/faq](https://docs.ollama.com/faq)）：

- **默认上下文仅 4096 tokens**，用 `OLLAMA_CONTEXT_LENGTH` 覆盖，或请求里传 `num_ctx`。→ **别以为默认值够用**：病历摘要很容易超 4K。
- **KV cache 量化**：`OLLAMA_KV_CACHE_TYPE` 默认 `f16`；`q8_0` 约省一半显存、精度损失极小（官方推荐非 f16 时使用）；`q4_0` 约省 3/4 但有可感知损失。官方特别提示：**GQA 头数高的模型（举例即 Qwen2）受 KV 量化影响更明显**。
- **Flash Attention 默认自动启用**，`OLLAMA_FLASH_ATTENTION` 可强制开关；开启后 KV 量化才生效。

Qwen 官方 README 另有一条实战提醒：**Ollama 默认 `num_ctx` 与小 `num_predict` 对 Qwen3 会出问题，建议显式设置**（[Qwen 官方 README](https://github.com/QwenLM/Qwen2.5/blob/main/README.md)，该仓库当前内容为 Qwen3）。同时推荐 `llama.cpp >= b5401` 以获得 Qwen3 完整支持。

**显存预算推导（估算，非实测）**：7B Q4 权重 4.7 GB + 4K 上下文 KV（f16，GQA 下约 0.3–0.6 GB）+ 计算缓冲 → 已接近 6 GB 上限；一旦把上下文提到 8K，几乎必然发生部分层卸载到 CPU。**这是"7B 在 6 GB 上能跑但不敢放大上下文"的根因。**

### 1.4 本机实测（本次调研的实际环境）

```
CPU: Intel i5-12450H（8 核 / 12 线程）
内存: 16.9 GB（TotalPhysicalMemory 16911810560）
GPU: NVIDIA GeForce RTX 3060 Laptop GPU（AdapterRAM 4293918720，即 6 GB 级；32 位字段截断，实际按 6 GB 计）
nvidia-smi: Failed to initialize NVML: Unknown Error
```

⚠️ **未验证项**：`nvidia-smi` 报 NVML 初始化失败（环境中同时存在 `OrayIddDriver Device` 虚拟显示驱动，怀疑与远程桌面/虚拟显卡冲突）。驱动或 WDDM 异常会导致 Ollama 静默退回 CPU。**赛前必须在比赛机上跑一次 `ollama ps` 确认 `PROCESSOR` 列是 `100% GPU` 而不是 `100% CPU` 或 `48%/52% CPU/GPU`。**

---

## 2. 离线打包：体积账与分发方式

### 2.1 体积预算

| 组成 | 体积 | 依据 |
| --- | --- | --- |
| Ollama Windows 安装包 | 约 GB 级（含 CUDA/ROCm 库） | [ollama.com/download](https://ollama.com/download) |
| 模型（二选一） | 3B ≈ **1.9 GB** / 7B ≈ **4.7 GB** / R1-8B ≈ 5.2 GB | [qwen2.5](https://ollama.com/library/qwen2.5) · [deepseek-r1](https://ollama.com/library/deepseek-r1) |
| 或 llama.cpp 方案 | 单个二进制（数百 MB 级，含 CUDA 后端）+ 单个 GGUF | [llama.cpp releases](https://github.com/ggml-org/llama.cpp/releases) |
| **合计（Ollama + 7B）** | **≈ 5–6 GB** | 一个 U 盘可装，可内网共享 |

**分发建议**：`llama.cpp` 的"一个 exe + 一个 .gguf"在"断网拷贝"场景下最省事、最少依赖；Ollama 胜在开箱即用的 API 与模型管理。二者都提供 OpenAI 兼容端点，后端代码无需区分。

### 2.2 三种离线落地方式（均有官方文档支撑）

1. **模型目录整体拷贝**：模型保存在 `C:\Users\<用户名>\.ollama\models`（Windows），可用 `OLLAMA_MODELS` 改路径。**直接把该目录拷到目标机，即完成离线部署**。来源：[docs.ollama.com/faq](https://docs.ollama.com/faq#where-are-models-stored)
2. **GGUF + Modelfile 现场创建**：Ollama 支持 `FROM /path/to/file.gguf` + `ollama create my-model`，**全程不需要联网**（Ollama 不做量化，需提前用 `llama-quantize` 准备 GGUF）。来源：[docs.ollama.com/import](https://docs.ollama.com/import)
3. **纯本地模式，物理断云**：在 `~/.ollama/server.json` 设 `"disable_ollama_cloud": true`，或环境变量 `OLLAMA_NO_CLOUD=1`，日志会显示 `Ollama cloud disabled: true`。**现场演示前务必开启**，否则可能出现"本地跑着跑着走了云"的诡异行为。来源：[docs.ollama.com/faq](https://docs.ollama.com/faq)

### 2.3 现场启动的两个坑（官方文档直接给出解法）

- **首字延迟**：模型默认加载后仅驻留 5 分钟。赛前用空请求预热：`curl http://localhost:11434/api/chat -d '{"model":"qwen2.5:3b"}'`，或 `keep_alive: -1` 常驻内存。来源：[faq](https://docs.ollama.com/faq)
- **并发放大显存**：`OLLAMA_NUM_PARALLEL` 会让上下文按并发数翻倍（2K × 4 并发 = 8K 上下文 + 额外内存）。**演示机请保持 1**，否则 6 GB 会被瞬间吃穿。来源：[faq](https://docs.ollama.com/faq)
- 附：Windows/macOS 上 Ollama 会注册为登录自启项，比赛机上建议在任务管理器禁用，改为手动启动以便控制环境。

---

## 3. 医疗问答：最小 RAG 与"不编造"的工程手段

### 3.1 最小闭环（不引入向量数据库也能跑）

```
用户提问
  → ① 结构化过滤：限定 患者ID / 时间窗 / 文书类型（SQL，本系统已有数据）
  → ② 召回：关键词或 SQL 全文匹配 top-k（万级病历用数据库 LIKE/MATCH 足够；超 10 万条再上向量）
  → ③ 组装提示词：只给召回片段，每段带 【S1】【S2】编号，明确"仅可依据下列材料回答"
  → ④ 生成：要求返回固定 JSON（answer / citations[] / confidence）
  → ⑤ 校验：citations 必须全部来自 ① 的编号集合，否则前端置灰 + 提示"未找到依据"
  → ⑥ 拒答兜底：召回为空 → 直接返回"库内无相关材料"，不进入生成
  → ⑦ 医生复核：结论旁"标记已复核"按钮 + 操作留痕（人、时间、意见）
```

### 3.2 让"引用"变成可校验的结构，而不是文案

Ollama 支持**结构化输出**（对响应施加 JSON schema），请求里 `"format": "json"` 即可，官方文档明确这是"可靠抽取结构化数据"的手段。**这是把"请引用来源"从祈祷变成校验的唯一低成本办法**：模型输出 `citations` 数组，后端与召回 ID 做集合比对，对不上就丢弃该答案。
来源：[docs.ollama.com/capabilities/structured-outputs](https://docs.ollama.com/capabilities/structured-outputs)。云端侧 DeepSeek 也提供 JSON Output（见其定价页 Features 表，[api-docs.deepseek.com](https://api-docs.deepseek.com/quick_start/pricing)）。

### 3.3 防编造的 5 条硬约束（按有效性排序）

1. **召回为空 → 不生成**（最有效，消除绝大多数无依据发挥）
2. **引用集合校验**（机械可验证，不依赖模型自觉）
3. **温度调低 + `num_predict` 限制**（限制发散与长篇自由发挥）
4. **提示词白名单**：只允许引用给定编号；模板固定化（先结论、再依据、再"仅供辅助"）
5. **答案分级**：`confidence: low` 强制前端加醒目提示并要求医生复核

> 反面提醒：小参数模型（≤3B）在中文医疗语料上的知识面很窄，**指望它"知道"指南内容是错的方向**；它的正确职责是"把检索到的内容组织成人话"，医学事实必须来自检索材料。

---

## 4. 合规：三条不可越过的线

### 4.1 《互联网诊疗监管细则（试行）》（国卫办医发〔2022〕2 号，2022-02-08 生效）

- **第十三条**：医师接诊前需实名认证，确保由本人提供诊疗服务。**"其他人员、人工智能软件等不得冒用、替代医师本人提供诊疗服务。"**
- **第二十一条**：**"处方应由接诊医师本人开具，严禁使用人工智能等自动生成处方。"**

来源：国家卫健委办公厅/国家中医药局办公室印发全文（[国家卫健委发布稿转载](https://www.ahwsjd.cn/guifanxingwenjian/512.html)、[政策解读](https://www.legal500.com/intelligence/china/food-drugs-healthcare-life-sciences/han-kun-%E2%80%A2-opinion-interpretation-of-the-detailed-rules-for-the-supervision-of-internet-diagnosis-and-treatment-trial)）。
**解读**：AI 在此框架下只能是"辅助诊疗、信息支持或管理工具"，不能脱离医疗责任主体独立运行。第十二/十三条覆盖的是**诊疗服务全环节**（诊断、开方），不只是"接诊"二字。

### 4.2 《生成式人工智能服务管理暂行办法》（2023-08-15 施行）

- **第二条**：适用于"利用生成式 AI 技术向**境内公众**提供生成文本…的服务"；同时明确"**未向境内公众提供**生成式 AI 服务的"研发、应用方**不适用**本办法。
- **第四条**：不得生成"虚假有害信息"；不得危害他人身心健康。
- **第十条**：提供者应**明确并公开适用人群、场合、用途**。

来源：[中国政府网 · 国务院公报（2023 年第 24 号）](https://www.gov.cn/gongbao/2023/issue_10666/202308/content_6900864.html)。
**解读**：院内/比赛演示（非公众服务）有豁免空间；**一旦对外网开放或面向真实患者，即落入监管范围**，需要备案与内容安全措施。这个边界决定了"能不能上线"。

### 4.3 落地清单（直接可抄进验收清单）

- [ ] 每屏显式免责声明：**"本内容由 AI 依据院内材料生成，仅供医务人员参考，不构成诊断意见，不能替代医师判断。"**
- [ ] 输出层硬性禁止词/句式：诊断结论、用药剂量、处方、"建议服用…"
- [ ] 所有结论必须可点击回溯到原始文书条目（引用即证据）
- [ ] 医生复核必选：未复核的 AI 内容不得进入病历正文/不得作为诊疗依据
- [ ] 审计日志：谁在何时问了什么、模型版本、召回条目、输出、是否被采纳
- [ ] 演示数据脱敏（姓名/身份证/手机号/住址），**不要拿真实患者数据上比赛演示机**
- [ ] 演示话术定位为"医生工作台的检索与摘要助手"，**不要说"AI 看病/AI 诊断"**

---

## 5. 云端 API 兜底

### 5.1 为什么后端可以"一套代码走两条路"

Ollama 的 API 在 `http://localhost:11434/v1`（OpenAI 兼容，[Qwen 官方 README](https://github.com/QwenLM/Qwen2.5/blob/main/README.md) 明确说明 Ollama 服务可经其 OpenAI 兼容 API 访问），llama.cpp 的 `llama serve` 暴露 `http://localhost:8080/v1`（[llama.cpp README](https://github.com/ggml-org/llama.cpp/blob/master/README.md)）。云端两家也走 OpenAI 格式。

**结论：后端只实现一个 `POST {base-url}/chat/completions` 客户端，本地/云端靠配置切换。** 这同时解决了"断网降级"和"现场切供应商"两个问题。

⚠️ **不能用 Spring AI**：Spring AI 官方 Getting Started 明确当前版本（2.0.x）支持 **Spring Boot 4.0.x / 4.1.x**；本仓库是 **Spring Boot 2.5.15 + Java 1.8**（`HRIP_Backend_match/pom.xml`），既不在支持范围，也无法升级（RuoYi 2.x 架构成熟、升级成本远超收益）。用 `RestTemplate` + `fastjson`（仓库已有依赖）即可。
来源：[docs.spring.io/spring-ai/reference/getting-started.html](https://docs.spring.io/spring-ai/reference/getting-started.html)

### 5.2 两条云端路线的硬数据

| 项 | DeepSeek 官方 API | 阿里云百炼（通义千问） |
| --- | --- | --- |
| 端点 | `https://api.deepseek.com`（OpenAI 格式；另有 `/anthropic` 格式） | `https://{WorkspaceId}.cn-beijing.maas.aliyuncs.com/compatible-mode/v1` |
| 模型 | `deepseek-flash` / `deepseek-v4-pro`；上下文 1M，最大输出 384K | 通义系列（qwen 系列，含 max/flash 等） |
| 价格（flash 档，每 1M tokens） | 输入 缓存未命中 **$0.15**（非高峰）/ $0.3（高峰）；输出 **$0.6** / $1.2 | 见百炼计费页（按模型分档） |
| 特点 | 极便宜、上下文超大；官方声明支持 JSON Output / Tool Calls | 国内合规主体、内网/专线可选、中文医疗语料生态更好 |
| 来源 | [api-docs.deepseek.com/quick_start/pricing](https://api-docs.deepseek.com/quick_start/pricing) | [help.aliyun.com · OpenAI Chat 接口兼容](https://help.aliyun.com/zh/model-studio/compatibility-of-openai-with-dashscope) |

**成本量级**：一次病历问答约 2–4K 输入 + 300–500 输出 tokens，按 flash 非高峰价 ≈ **$0.0005/次**（不到半分钱人民币），整场演示几十次调用成本可忽略。**成本不是决策变量，网络与账号才是。**

### 5.3 "哪条路更稳"的判断

| 现场条件 | 推荐策略 |
| --- | --- |
| 有稳定外网 + 可用 key | **云端为主**：质量显著优于 3B 本地模型，演示效果更好 |
| 外网不稳定 / 会场 WiFi 限速 | **本地为主 + 云端可选**；后端超时（如 8s）自动回落本地，界面标注"离线模式" |
| 完全断网 | **仅本地**；提前 `OLLAMA_NO_CLOUD=1` 防误连，赛前预热模型 |
| 不许数据出院 | **仅本地**（此时合规诉求压倒效果诉求） |

**赛前必做**：云端准备**两个** key（DeepSeek + 百炼），本地准备**两个**模型（3B 稳、7B 好看）；断网演练一次（禁网卡而非拔网线，验证的是应用层）。

---

## 6. 三档硬件：具体建议

### A 档 —— 6 GB 显存 + 16 GB 内存（= 本开发机这一档，最可能是比赛机）

**配置**：`qwen2.5:7b`（4.7 GB）全 GPU + `num_ctx 4096` + `OLLAMA_KV_CACHE_TYPE=q8_0` + 显式 `num_predict 512`

- **先跑这条命令验证，再谈优化**：`ollama ps` → 必须显示 `100% GPU`。若显示 `xx%/yy% CPU/GPU`，**立刻降到下一条**。
- **保底配置**：`qwen2.5:3b`（1.9 GB）+ `num_ctx 4096` → 显存余量充足，可开 Flash Attention + KV f16，稳定性最好。
- **想要"推理型"观感**：`deepseek-r1:8b`（5.2 GB）—— 但它在 6 GB 上几乎必然部分卸载，且思维链会拉长输出时间，**只适合"我演示一次给你看"，不适合连续问答**。
- **不要做**：14B 及以上（9 GB 起，直接出局）；并发 >1；上下文 >8K。
- 演示节奏：单轮问答、输出 ≤300 字、把"检索到的引用列表"和答案一起展示（既填补等待时间，又体现可信度）。

### B 档 —— 无独显，纯 CPU + 16 GB 内存

**配置**：`qwen2.5:3b`（1.9 GB，Q4）+ 线程数 = **物理核数**（本例 8）

- 期望管理：CPU 生成速度是"可读"级别，不是"流畅"级别。**演示设计必须让等待有意义**——先秒出检索结果与引用，再逐字流式输出答案。
- 上下文压到 **2048**，`num_predict` 压到 256；单次会话只留 1–2 轮历史（历史会线性吃内存）。
- `qwen2.5:7b` 在这种机器上**只用于离线预处理**（批量摘要、脱敏），不做实时对话。
- 有 `OLLAMA_NUM_PARALLEL=1` + 关闭其他 Electron 类应用（会抢内存）。

### C 档 —— 无独显且弱机 / 集成显卡 / 内存 ≤8 GB

**结论：放弃"生成式对话"，改形态。**

- **方案 C1（推荐）**：检索 + 模板化摘要。把"AI 回答"降级为"检索结果 + 结构化拼装 + 规则化摘要"，零模型依赖、零等待、零编造风险，演示反而更稳。
- **方案 C2**：`qwen2.5:0.5b`（398 MB）/ `qwen2.5:1.5b`（986 MB）**只做"把检索片段改写成一句通顺的话"**，不做知识问答。
- **方案 C3**：纯云端（若允许联网）。此时"离线"卖点不存在，改为强调"数据脱敏 + 医生复核 + 引用可追溯"。

---

## 7. 给本项目的落地路线（建议，非本票实施范围）

1. **后端**：新增独立模块（如 `ruoyi-ai`）或 `ruoyi-system` 下的独立包；只依赖 HTTP（`RestTemplate`）+ 现有 `fastjson`；**不引入 Spring AI**。
2. **配置项**：`ai.enabled`、`ai.provider=local|cloud`、`ai.base-url`、`ai.model`、`ai.timeout-ms`、`ai.fallback-to-local`。
3. **接口**：`POST /ai/chat`（可选 SSE 流式）、`GET /ai/health`（探活本地模型，供前端显示"离线/在线"徽标）。
4. **检索**：先用现有病历表 + 数据库全文检索，规模 <10 万条不建议上向量库；embedding 可用 Ollama 内置小模型（官方 embeddings 文档显示可直接 `ollama run embeddinggemma` 取向量，[docs.ollama.com/capabilities/embeddings](https://docs.ollama.com/capabilities/embeddings)），避免引入 Python 生态。
5. **前端**：对话抽屉 + 来源折叠面板 + 免责声明条 + "标记已复核"。
6. **验收用例（必须能过）**：
   - 物理断网后完整跑通一轮问答
   - 问库外问题（如"某新药剂量"）→ **必须拒答**，不得编造
   - 答案中每个引用都能点开对应原始文书
   - 冷启动首字延迟可接受（≤5s），且 `ollama ps` 显示 `100% GPU`
   - 输出中不出现诊断结论与处方字样

---

## 8. 未验证项与风险

| 风险 | 说明 | 处置 |
| --- | --- | --- |
| **GPU 可用性未实测** | 本机 `nvidia-smi` NVML 失败，疑似 Oray 虚拟显示驱动冲突；驱动异常会让 Ollama 静默退 CPU | 赛前在目标机跑 `ollama ps` 验证；必要时重装 NVIDIA 驱动 |
| **tok/s 未实测** | 本文速度结论均为"体积 + 上下文"推导，非基准实测 | 用 `llama-bench` 或实际问答计时补测 |
| **7B 在 6 GB 上是否 100% GPU** | 取决于 KV/FlashAttention/驱动版本，必须实测 | 见 A 档验证命令 |
| **比赛机硬件未知** | 可能为集显、Windows ARM、或 8 GB 内存 | 按 §6 三档各准备一套参数，现场按 `ollama ps` 结果切换 |
| **医疗指南语料版权** | 临床指南/规范原文入库涉及授权 | 演示用脱敏自造语料 + 公开科普材料，避免直接入库受版权保护的指南全文 |
| **云端不可用** | 会场网络策略、账号余额、额度限制 | 双 key 双云端 + 本地模型；断网演练 |
| **前置条件未确认** | 本仓库同时存在 [`to-questionnaire-competition-ai-demo.md`](../../to-questionnaire-competition-ai-demo.md)（《比赛期间环境与技术约束调查问卷》），其中 5 条 ★ 问题直接决定本方案是否成立：能否自带笔记本并自行安装、现场断网程度、统一机器的显存与管理员权限、演示是否允许录屏、技术栈是否受限。**这些答案未回填前，本文的三档配置只能当作预案，不能当定稿。** | 问卷回收后再锁定 A/B/C 档；若"不允许自带机 + 不允许装软件"，则本方案作废，改"录屏 + 云端" |
| **合规边界** | 仅内部演示可豁免《生成式 AI 办法》，对外即受监管 | 演示定位写明"辅助工具"，不面向公众开放 |

> 附注：`AGENTS.md` 提到根目录 `GLOSSARY.md` 与 `docs/adr/`，本次核查**两者均不存在**（仅有 `docs/agents`、`docs/fixes`、`docs/retro`）。本文按任务指定路径落在新建的 `docs/research/`，与现有 `docs/*` 目录约定一致。

---

## 附录：来源清单（全部为一手材料）

**推理引擎 / 运行时**
- Ollama 硬件支持（GPU 兼容性与驱动版本）— https://docs.ollama.com/gpu
- Ollama 本地 FAQ（默认上下文 4096、`ollama ps` 的 PROCESSOR 列、KV cache 量化、模型存储路径、`OLLAMA_NO_CLOUD`、`keep_alive`、并发与显存）— https://docs.ollama.com/faq
- Ollama 模型导入（GGUF + Modelfile，离线 `ollama create`）— https://docs.ollama.com/import
- Ollama 结构化输出（JSON schema 约束）— https://docs.ollama.com/capabilities/structured-outputs
- Ollama Embeddings — https://docs.ollama.com/capabilities/embeddings
- llama.cpp README（GGUF、`llama serve`、OpenAI 兼容 `/v1`、跨硬件定位）— https://github.com/ggml-org/llama.cpp/blob/master/README.md
- vLLM GPU 安装要求（Linux、CC 7.0+、CUDA 12.8）— https://docs.vllm.ai/en/latest/getting_started/installation/gpu/

**模型**
- Qwen2.5 模型库与体积/许可 — https://ollama.com/library/qwen2.5
- DeepSeek-R1 模型库与体积/许可（MIT）— https://ollama.com/library/deepseek-r1
- Qwen 官方 README（Apache 2.0、`llama.cpp>=b5401`、Ollama `num_ctx` 提醒、ModelScope 建议）— https://github.com/QwenLM/Qwen2.5/blob/main/README.md
- Qwen Speed Benchmark（显存与吞吐，H20 96GB 环境）— https://qwen.readthedocs.io/en/latest/getting_started/speed_benchmark.html

**框架 / 云端**
- Spring AI Getting Started（2.0.x ↔ Spring Boot 4.0/4.1）— https://docs.spring.io/spring-ai/reference/getting-started.html
- DeepSeek 模型与定价（1M 上下文、flash 价格、JSON Output）— https://api-docs.deepseek.com/quick_start/pricing
- 阿里云百炼 OpenAI 兼容接口（compatible-mode/v1）— https://help.aliyun.com/zh/model-studio/compatibility-of-openai-with-dashscope

**法规**
- 《互联网诊疗监管细则（试行）》国卫办医发〔2022〕2 号（第十三条、第二十一条）— https://www.ahwsjd.cn/guifanxingwenjian/512.html
- 《生成式人工智能服务管理暂行办法》（2023-08-15 施行，第二条/第四条/第十条）— https://www.gov.cn/gongbao/2023/issue_10666/202308/content_6900864.html
