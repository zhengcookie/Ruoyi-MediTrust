# Issue #1 数据修复方案：info 表按链上 ID 对齐

> 针对 issue #1「注册与登录的用户 ID 不同源」。
> **本文档只给方案，尚未在任何真实库上执行。** 所有 SQL 均已在隔离演练库 `mt_rehearsal` 上实跑验证。

## 0. 先决条件（当前不满足）

| 前提 | 现状 |
| --- | --- |
| FISCO 节点 `:20200` 在线 | **DOWN**，需先启动，否则拿不到链上 `getUserId` |
| 后端停止写入 | 修复后注册会显式写 id；迁移期间必须停写，否则并发注册会插到迁移中的表 |
| 已备份 | 见下方第 1 步 |

没拿到链上「name → id」权威映射之前，**不要执行任何对齐 SQL**。

## 1. 备份（必须先做）

```powershell
# 整库备份，命名沿用仓库 HRIP_Backend_match/sql/ 下既有习惯
& 'C:\Program Files\MySQL\MySQL Server 8.0\bin\mysqldump.exe' -uroot -p `
   --single-transaction --routines --triggers --default-character-set=utf8mb4 `
   meditrust > "HRIP_Backend_match\sql\meditrust_backup_$(Get-Date -Format 'yyyyMMdd_HHmmss').sql"

# 只备份 info 表（回滚用，最轻）
& 'C:\Program Files\MySQL\MySQL Server 8.0\bin\mysqldump.exe' -uroot -p `
   --single-transaction meditrust info > info_before_align.sql
```

**回滚**：`mysql -uroot -p meditrust < info_before_align.sql`
（回滚前需 `DROP TABLE info` 或先 `TRUNCATE`，否则主键冲突。）

## 2. 从链上取权威映射

后端启动后调用 `getAllPatientsName` / `getUserId(name)`，或直接查合约的 `nameToUserId`：

```java
// BlockServiceImpl.getAllPatientsName() 已实现，返回 List<{patientId, patientName}>
```

把结果落成一张映射表（**临时表，只在迁移脚本里用**）：

```sql
CREATE TABLE chain_map (
  chain_id bigint PRIMARY KEY,
  name     varchar(50) NOT NULL,
  UNIQUE KEY uk_name (name)
);
-- 由 getAllPatientsName() 的结果填入：
INSERT INTO chain_map VALUES
  (1,'cookie'),   -- ← 以链上实测为准，不要照抄
  (2,'testdoc'),
  (3,'zheng');
```

> 说明：`users` 表当前 0 行，且后端 Java 代码里**没有出现任何对 `users` 表的读写**，
> 登录只走 `info` 表。所以本次对齐只处理 `info`，`users` 表可暂不处理。

## 3. 预检：先看清差异再动手

```sql
USE meditrust;
SELECT
  i.id                         AS db_id,
  COALESCE(c.chain_id, i.id)   AS chain_id,
  i.name,
  CASE WHEN c.chain_id IS NULL   THEN 'CONFLICT: 库里有、链上无（孤儿行）'
       WHEN c.chain_id <> i.id   THEN 'MISMATCH: 需重排'
       ELSE 'OK: 已一致' END     AS verdict
FROM info i LEFT JOIN chain_map c ON c.name = i.name
UNION ALL
SELECT NULL, c.chain_id, c.name, 'MISSING: 链上有、库里无（登录仍会失败）'
FROM chain_map c LEFT JOIN info i ON i.name = c.name
WHERE i.id IS NULL
ORDER BY 4, 1;
```

四类结论的含义：

| verdict | 含义 | 处理 |
| --- | --- | --- |
| OK | 两侧一致 | 无需动 |
| MISMATCH | ID 错位 | 本脚本重排 |
| CONFLICT | 库有链无（孤儿/历史测试行） | 改名隔离，不删 |
| MISSING | 链有库无 | **本脚本不解决**，登录仍会失败，需人工补录或从链上重建 |

## 4. 对齐（在一个事务里）

```sql
USE meditrust;
START TRANSACTION;

-- 4.0 孤儿行先改名隔离（不删数据，可逆）
UPDATE info SET name = CONCAT('__ORPHAN__', id, '__', name)
 WHERE name NOT IN (SELECT name FROM chain_map);

-- 4.1 全部搬进临时负 id 区间，给重排让出位置
--     必须先搬：zheng 4→3 时，若 3 尚被占用会直接主键冲突
UPDATE info SET id = -id;

-- 4.2 按链上 chain_id 落到正位
UPDATE info i JOIN chain_map c ON c.name = i.name SET i.id = c.chain_id;

-- 4.3 关键修正：4.2 只按 name 匹配，孤儿匹配不到会滞留在负数 id。
--     把仍在负数的行搬进高位保留区，既不复用链上 id，也不占低段
UPDATE info SET id = 1000000 + (-id) WHERE id < 0;

-- 4.4 自增推到链上 max 之后，杜绝再次撞号
SET @next = (SELECT COALESCE(MAX(chain_id),0)+1 FROM chain_map);
SET @s = CONCAT('ALTER TABLE info AUTO_INCREMENT = ', @next);
PREPARE st FROM @s; EXECUTE st; DEALLOCATE PREPARE st;

COMMIT;
```

### 为什么 4.3 是必需的

演练中被实测抓出来的坑：只写 4.1 + 4.2 时，链上不存在的孤儿行**会留在 `id = -99`** 这种负数 id 上。
虽然数据没丢，但后端一旦按 id 取值就会出现负数主键。4.3 将其搬入 `1000000+` 高位区隔离。

## 5. 验证

```sql
USE meditrust;
-- 5.1 不应再有负数 id
SELECT COUNT(*) AS bad_negative FROM info WHERE id < 0;
-- 期望 0

-- 5.2 链上有的用户，库里 id 必须相等
SELECT c.name, c.chain_id, i.id AS db_id
FROM chain_map c LEFT JOIN info i ON i.name = c.name
WHERE i.id IS NULL OR i.id <> c.chain_id;
-- 期望 0 行

-- 5.3 自增必须越过 max(chain_id)
SHOW CREATE TABLE info;
-- 看 AUTO_INCREMENT 是否 = max(chain_id)+1
```

然后**端到端**验一次：用 `zheng` 走登录，必须 200；再注册一个新账号，立刻用该账号登录，必须 200。

## 6. 清理

```sql
DROP TABLE chain_map;                       -- 临时映射表
-- 确认孤儿行确实无用后再删（建议先观察一段时间）
-- DELETE FROM info WHERE id >= 1000000;
```

## 7. 已知风险与边界

1. **MISSING 类不解决**：链上有、库里无的账号（如 `testdoc`）对齐后登录仍会失败。
   本方案只修「两边都有但对不上」的情形，缺失账号需另定策略（重建 or 从链上拉取资料补录）。
2. **迁移期间必须停写**：后端在跑时执行 ALTER AUTO_INCREMENT 与 id 重排，可能与注册并发冲突。
3. **id 是对外暴露的**（前端 `localStorage.setItem("userId", res.id)`）：重排会让已登录用户的本地缓存 id 失效，需让其重新登录。
4. **无外键引用 info.id**（已实测 `fk_refs_to_info = 0`），appointments / medical_record 用的是 `patient_name` 等字符串字段，所以重排 id 不会破坏关联。
5. **不要照抄任何看起来"对"的数字**（比如 id=1/4/3）。一律以迁移当时链上 `getUserId` 的实测结果为准。

---

## 附：关于真实库当前的一个事实

诊断过程中我跑临时验证工装时，`meditrust_test` 库尚未创建，JDBC 默认库名回落到了 `meditrust`，
工装里的 `DELETE FROM info` 因此作用到了真实库；空表状态下插入又推进了自增计数器，
实测 `AUTO_INCREMENT` 从 5 变成了 **785**。

- 数据行完好：仍是 `id=1 cookie`、`id=4 zheng` 两行，内容未被改动（已核对）
- 被改动的只有自增计数器，属于无害残留，第 4.4 步会把它重新设成正确值
- 责任是我在写工装时用系统属性兜底库名，没有写死；已有隔离库 `meditrust_test` 后不再发生
