package com.ruoyi.system.service.blockchain;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.Locale;

import com.alibaba.fastjson2.JSONObject;

/**
 * #129：V2 合约登记（medical_contract_registry）的幂等运维写入（纯 JDBC，不依赖 Spring 容器）。
 *
 * <p>规则（第一性原理：登记表是线上写入路由的唯一事实来源，运维脚本绝不能顺手改路由）：
 * <ul>
 *   <li>V2 首次登记固定为 {@code PREPARING}；绝不修改任何其它行的 role，尤其不 demote V1 的 ACTIVE_WRITE。</li>
 *   <li>重跑只刷新 code_hash / deploy_tx_hash / remark / updated_at，<b>不覆盖已有 role</b>（管理员已切到 ACTIVE_WRITE 或已回滚为 READ_ONLY 后，脚本重跑不会把线上路由改回去）。</li>
 *   <li>同群组同版本（group_id + contract_version='V2'）只允许一条记录：已登记了不同地址时直接拒绝，避免重复部署产生错乱台账。</li>
 *   <li>写入前后都读取 ACTIVE_WRITE：若 ACTIVE_WRITE 在本次事务中被改变，回滚并报错。</li>
 * </ul>
 */
public final class V2RegistryRegistrar {

    public static final String CONTRACT_NAME = "MedicalEvidence";
    public static final String CONTRACT_VERSION_V2 = "V2";
    public static final String ROLE_PREPARING = "PREPARING";
    public static final String ROLE_ACTIVE_WRITE = "ACTIVE_WRITE";
    public static final String ROLE_READ_ONLY = "READ_ONLY";

    private V2RegistryRegistrar() {
    }

    public static String normalizeAddress(String address) {
        if (address == null) {
            return null;
        }
        String s = address.trim().toLowerCase(Locale.ROOT);
        if (s.isEmpty()) {
            return null;
        }
        return s.startsWith("0x") ? s : ("0x" + s);
    }

    /** 读取某群组当前 ACTIVE_WRITE 的合约地址（没有则为 null）。 */
    public static String selectActiveWrite(Connection conn, int groupId) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement(
                "SELECT contract_address FROM medical_contract_registry WHERE group_id = ? AND role = 'ACTIVE_WRITE' ORDER BY id LIMIT 1")) {
            ps.setInt(1, groupId);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? normalizeAddress(rs.getString(1)) : null;
            }
        }
    }

    /**
     * 幂等登记 V2 为 PREPARING。调用方持有连接；本方法在一个事务内完成并在返回前提交（失败回滚）。
     *
     * @return action（INSERTED/UPDATED）、id、role、activeWriteBefore、activeWriteAfter
     */
    public static JSONObject ensureV2Preparing(Connection conn, int groupId, String contractAddress, String codeHash,
                                               String deployTxHash, String remark) throws SQLException {
        String v2Address = normalizeAddress(contractAddress);
        if (v2Address == null || !v2Address.matches("0x[0-9a-f]{40}")) {
            throw new IllegalArgumentException("V2 合约地址不合法: " + contractAddress);
        }
        if (codeHash == null || codeHash.trim().isEmpty()) {
            throw new IllegalArgumentException("code_hash 不能为空（应填链上运行时字节码的 keccak256）");
        }
        if (deployTxHash == null || deployTxHash.trim().isEmpty()) {
            throw new IllegalArgumentException("deploy_tx_hash 不能为空");
        }
        boolean oldAutoCommit = conn.getAutoCommit();
        conn.setAutoCommit(false);
        try {
            String activeBefore = selectActiveWrite(conn, groupId);
            Long existingId = null;
            String existingAddress = null;
            String existingRole = null;
            int v2Rows = 0;
            try (PreparedStatement ps = conn.prepareStatement(
                    "SELECT id, contract_address, role FROM medical_contract_registry WHERE group_id = ? AND contract_version = ? ORDER BY id FOR UPDATE")) {
                ps.setInt(1, groupId);
                ps.setString(2, CONTRACT_VERSION_V2);
                try (ResultSet rs = ps.executeQuery()) {
                    while (rs.next()) {
                        v2Rows++;
                        existingId = rs.getLong(1);
                        existingAddress = normalizeAddress(rs.getString(2));
                        existingRole = rs.getString(3);
                    }
                }
            }
            if (v2Rows > 1) {
                throw new IllegalStateException("合约登记表已存在 " + v2Rows + " 条 V2 记录（group=" + groupId + "），台账异常，拒绝自动修复；请人工核对");
            }
            String action;
            if (existingId == null) {
                String sql = "INSERT INTO medical_contract_registry (contract_name, contract_version, contract_address, group_id, code_hash, deploy_tx_hash, role, remark, created_at, updated_at) VALUES (?, ?, ?, ?, ?, ?, ?, ?, NOW(), NOW())";
                try (PreparedStatement ps = conn.prepareStatement(sql, Statement.RETURN_GENERATED_KEYS)) {
                    ps.setString(1, CONTRACT_NAME);
                    ps.setString(2, CONTRACT_VERSION_V2);
                    ps.setString(3, v2Address);
                    ps.setInt(4, groupId);
                    ps.setString(5, codeHash.trim());
                    ps.setString(6, deployTxHash.trim());
                    ps.setString(7, ROLE_PREPARING);
                    ps.setString(8, remark);
                    ps.executeUpdate();
                    try (ResultSet keys = ps.getGeneratedKeys()) {
                        if (keys.next()) {
                            existingId = keys.getLong(1);
                        }
                    }
                }
                if (existingId == null) {
                    try (PreparedStatement ps = conn.prepareStatement(
                            "SELECT id FROM medical_contract_registry WHERE group_id = ? AND contract_version = ? AND contract_address = ?")) {
                        ps.setInt(1, groupId);
                        ps.setString(2, CONTRACT_VERSION_V2);
                        ps.setString(3, v2Address);
                        try (ResultSet rs = ps.executeQuery()) {
                            if (rs.next()) {
                                existingId = rs.getLong(1);
                            }
                        }
                    }
                }
                existingAddress = v2Address;
                existingRole = ROLE_PREPARING;
                action = "INSERTED";
            } else {
                if (!v2Address.equals(existingAddress)) {
                    throw new IllegalStateException("合约登记表已存在地址不同的 V2 记录（id=" + existingId + ", address=" + existingAddress
                            + "）；拒绝重复部署覆盖。请人工核对旧行：若确认沿用旧地址，请用该旧地址与原始部署 state 重试；现有 state 的地址 " + v2Address + " 不会被登记");
                }
                // 幂等重跑：只刷新元数据，绝不覆盖 role（已切 ACTIVE_WRITE 或已回滚 READ_ONLY 都不动）
                try (PreparedStatement ps = conn.prepareStatement(
                        "UPDATE medical_contract_registry SET code_hash = ?, deploy_tx_hash = ?, remark = ?, updated_at = NOW() WHERE id = ?")) {
                    ps.setString(1, codeHash.trim());
                    ps.setString(2, deployTxHash.trim());
                    ps.setString(3, remark);
                    ps.setLong(4, existingId);
                    ps.executeUpdate();
                }
                action = "UPDATED";
            }
            String activeAfter = selectActiveWrite(conn, groupId);
            if (activeBefore != null && !activeBefore.equals(activeAfter)) {
                throw new IllegalStateException("登记 V2 时检测到 ACTIVE_WRITE 被改变（" + activeBefore + " -> " + activeAfter + "），已回滚");
            }
            if (existingRole == null) {
                existingRole = ROLE_PREPARING;
            }
            conn.commit();
            JSONObject out = new JSONObject();
            out.put("action", action);
            out.put("id", existingId);
            out.put("contractAddress", v2Address);
            out.put("role", existingRole);
            out.put("activeWriteBefore", activeBefore);
            out.put("activeWriteAfter", activeAfter);
            return out;
        } catch (SQLException | RuntimeException e) {
            try {
                conn.rollback();
            } catch (SQLException rollbackFailure) {
                e.addSuppressed(rollbackFailure);
            }
            throw e;
        } finally {
            try {
                conn.setAutoCommit(oldAutoCommit);
            } catch (SQLException ignored) {
                // 连接已坏时交给调用方关闭
            }
        }
    }

    /**
     * 回滚：仅改登记表角色，V2 置 READ_ONLY、V1 置 ACTIVE_WRITE（同事务）。不删除 V2 记录、不改 V2 锚定地址，
     * 历史 V2 存证仍按其 anchor_contract_address 查询与验真；V1 配置（FISCO_EVIDENCE_ADDRESS 等）保持原样。
     */
    public static JSONObject rollbackToV1(Connection conn, int groupId, String v1Address) throws SQLException {
        String target = normalizeAddress(v1Address);
        if (target == null || !target.matches("0x[0-9a-f]{40}")) {
            throw new IllegalArgumentException("V1 合约地址不合法: " + v1Address);
        }
        boolean oldAutoCommit = conn.getAutoCommit();
        conn.setAutoCommit(false);
        try {
            Long v1Id = null;
            try (PreparedStatement ps = conn.prepareStatement(
                    "SELECT id FROM medical_contract_registry WHERE group_id = ? AND contract_address = ? ORDER BY id LIMIT 1 FOR UPDATE")) {
                ps.setInt(1, groupId);
                ps.setString(2, target);
                try (ResultSet rs = ps.executeQuery()) {
                    if (rs.next()) {
                        v1Id = rs.getLong(1);
                    }
                }
            }
            if (v1Id == null) {
                throw new IllegalStateException("登记表中找不到 V1 合约记录: group=" + groupId + " address=" + target);
            }
            // 回滚 V2：仅将本群组 V2 记录（PREPARING / ACTIVE_WRITE）降为 READ_ONLY；不误伤其它只读记录
            int demoted = 0;
            try (PreparedStatement ps = conn.prepareStatement(
                    "UPDATE medical_contract_registry SET role = 'READ_ONLY', updated_at = NOW() WHERE group_id = ? AND contract_version = 'V2' AND id <> ? AND role <> 'READ_ONLY'")) {
                ps.setInt(1, groupId);
                ps.setLong(2, v1Id);
                demoted = ps.executeUpdate();
            }
            try (PreparedStatement ps = conn.prepareStatement(
                    "UPDATE medical_contract_registry SET role = 'ACTIVE_WRITE', updated_at = NOW() WHERE id = ?")) {
                ps.setLong(1, v1Id);
                ps.executeUpdate();
            }
            String activeAfter = selectActiveWrite(conn, groupId);
            if (!target.equals(activeAfter)) {
                throw new IllegalStateException("回滚后 ACTIVE_WRITE 不是 V1: " + activeAfter);
            }
            conn.commit();
            JSONObject out = new JSONObject();
            out.put("v1Id", v1Id);
            out.put("demotedRows", demoted);
            out.put("activeWrite", activeAfter);
            return out;
        } catch (SQLException | RuntimeException e) {
            try {
                conn.rollback();
            } catch (SQLException rollbackFailure) {
                e.addSuppressed(rollbackFailure);
            }
            throw e;
        } finally {
            try {
                conn.setAutoCommit(oldAutoCommit);
            } catch (SQLException ignored) {
                // ignore
            }
        }
    }
}
