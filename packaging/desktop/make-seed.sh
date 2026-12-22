#!/usr/bin/env bash
# make-seed.sh — 生成桌面端建库所需的「旧版业务表」基线种子。
#
# 背景：upgrade_t2_medical_model.sql 是对已存在的业务表做 ALTER 迁移，
#       它不负责创建 appointments / medical_record / info / users 这些旧表。
#       全新库直接跑 t2 会报 Table 'meditrust.medical_record' doesn't exist。
#
# 做法：从 HRIP_Backend_match/sql 下最新的 meditrust_backup_*.sql 里
#       只抽取医疗业务表的 DDL（不含任何 INSERT，不碰 sys_* / qrtz_*），
#       生成 runtime/seed/upgrade_t0_legacy_schema.sql。
set -euo pipefail
HERE="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
REPO="$(cd "${HERE}/../.." && pwd)"
SQL_DIR="${REPO}/HRIP_Backend_match/sql"
OUT_DIR="${1:-${REPO}/build/desktop/MediTrust/runtime/seed}"
OUT="${OUT_DIR}/upgrade_t0_legacy_schema.sql"

SRC="$(ls -1 "${SQL_DIR}"/meditrust_backup_*.sql 2>/dev/null | sort -V | tail -n 1 || true)"
[[ -n "${SRC}" && -f "${SRC}" ]] || { echo "缺少 meditrust_backup_*.sql 备份导出" >&2; exit 1; }
echo "源：${SRC}"

TABLES="appointments info medical_record medical_records users"
mkdir -p "${OUT_DIR}"

{
    cat <<HDR
-- ============================================================
-- T0 旧版业务表基线（仅 DDL，无数据）
-- 由 packaging/desktop/make-seed.sh 从 $(basename "${SRC}") 抽取：
--   ${TABLES}
-- 目的：为 upgrade_t2_medical_model.sql 的 ALTER 迁移提供已存在的旧表。
-- 不含 sys_* / qrtz_*：RuoYi 与 Quartz 表由 ry_20231130.sql、quartz.sql 建立。
-- 权威性见 docs/medical-identity-baseline.md:27。
-- ============================================================
SET NAMES utf8mb4;
USE meditrust;
SET FOREIGN_KEY_CHECKS=0;

HDR
    # 注意：这里不用 gawk 的 match(str,re,array) 三参形式，Ubuntu 默认是 mawk。
    awk -v want="${TABLES}" '
        BEGIN { n = split(want, a, " "); for (i = 1; i <= n; i++) keep[a[i]] = 1; state = 0; pending = "" }
        {
            line = $0
            if (substr(line, 1, 21) == "DROP TABLE IF EXISTS ") {
                p = index(line, "`")
                if (p > 0) {
                    q = index(substr(line, p + 1), "`")
                    if (q > 0) {
                        t = substr(line, p + 1, q - 1)
                        if (t in keep) { print ""; print line; pending = t; state = 1; next }
                    }
                }
            }
            if (substr(line, 1, 14) == "CREATE TABLE `") {
                q = index(substr(line, 15), "`")
                if (q > 0) {
                    t = substr(line, 15, q - 1)
                    if (t in keep) {
                        if (pending != t) { print ""; print "-- (no preceding DROP for " t ")" }
                        print line; state = 1; next
                    }
                }
            }
            if (state == 1) {
                print line
                if (substr(line, 1, 9) == ") ENGINE=") { state = 0; pending = "" }
            }
        }
    ' "${SRC}"
    echo ""
    echo "SET FOREIGN_KEY_CHECKS=1;"
} > "${OUT}"

echo "已生成 ${OUT}（$(wc -l < "${OUT}") 行）"
grep -c '^CREATE TABLE' "${OUT}" || true
