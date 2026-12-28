package com.ruoyi.system.service.blockchain;

import static org.junit.jupiter.api.Assertions.*;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.Statement;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.alibaba.fastjson2.JSONObject;

/** #129：V2 登记幂等（PREPARING、不 demote V1、重跑不覆盖 role、地址冲突拒绝、回滚只改 role）。 */
class V2RegistryRegistrarTest {

    private static final String V1 = "0xfd1dc8cc0ecc4cfc357ee8b2158272142813b006";
    private static final String V2 = "0x1111111111111111111111111111111111111111";
    private static final String V2_OTHER = "0x2222222222222222222222222222222222222222";
    private Connection conn;

    @BeforeEach
    void setUp() throws Exception {
        conn = DriverManager.getConnection("jdbc:h2:mem:v2reg" + System.nanoTime() + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1", "sa", "");
        try (Statement st = conn.createStatement()) {
            st.execute("CREATE TABLE medical_contract_registry (" +
                    "id BIGINT AUTO_INCREMENT PRIMARY KEY," +
                    "contract_name VARCHAR(128) NOT NULL DEFAULT 'MedicalEvidence'," +
                    "contract_version VARCHAR(32) NOT NULL DEFAULT 'V1'," +
                    "contract_address VARCHAR(128)," +
                    "group_id INT NOT NULL DEFAULT 1," +
                    "code_hash VARCHAR(128)," +
                    "deploy_tx_hash VARCHAR(128)," +
                    "role VARCHAR(32) NOT NULL DEFAULT 'READ_ONLY'," +
                    "remark VARCHAR(500)," +
                    "created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP," +
                    "updated_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP," +
                    "CONSTRAINT uk_contract_group_version_addr UNIQUE (group_id, contract_version, contract_address))");
            st.execute("INSERT INTO medical_contract_registry (contract_name, contract_version, contract_address, group_id, role, remark) VALUES ('MedicalEvidence', 'V1', '" + V1 + "', 1, 'ACTIVE_WRITE', 'v1 baseline')");
        }
    }

    @AfterEach
    void tearDown() throws Exception {
        if (conn != null) {
            conn.close();
        }
    }

    private int count(String where) throws Exception {
        try (Statement st = conn.createStatement(); ResultSet rs = st.executeQuery("SELECT COUNT(*) FROM medical_contract_registry WHERE " + where)) {
            rs.next();
            return rs.getInt(1);
        }
    }

    private String role(String address) throws Exception {
        try (Statement st = conn.createStatement(); ResultSet rs = st.executeQuery("SELECT role FROM medical_contract_registry WHERE contract_address = '" + address + "'")) {
            assertTrue(rs.next(), "missing row for " + address);
            return rs.getString(1);
        }
    }

    @Test
    void firstRunRegistersV2AsPreparingAndKeepsV1ActiveWrite() throws Exception {
        JSONObject out = V2RegistryRegistrar.ensureV2Preparing(conn, 1, V2, "abc123", "0xtx1", "v2 deploy");
        assertEquals("INSERTED", out.getString("action"));
        assertEquals("PREPARING", out.getString("role"));
        assertEquals(V1, out.getString("activeWriteBefore"));
        assertEquals(V1, out.getString("activeWriteAfter"));
        assertEquals("PREPARING", role(V2));
        assertEquals("ACTIVE_WRITE", role(V1));
        assertEquals(1, count("role = 'ACTIVE_WRITE'"));
        assertEquals(1, count("contract_version = 'V2'"));
    }

    @Test
    void rerunIsIdempotentUpdatesMetadataOnlyAndKeepsSingleRow() throws Exception {
        V2RegistryRegistrar.ensureV2Preparing(conn, 1, V2, "abc123", "0xtx1", "v2 deploy");
        JSONObject second = V2RegistryRegistrar.ensureV2Preparing(conn, 1, V2.toUpperCase().replace("0X", "0x"), "def456", "0xtx1", "v2 deploy rerun");
        assertEquals("UPDATED", second.getString("action"));
        assertEquals(1, count("contract_version = 'V2'"));
        assertEquals(2, count("1=1"));
        assertEquals("PREPARING", role(V2));
        assertEquals("ACTIVE_WRITE", role(V1));
        try (Statement st = conn.createStatement(); ResultSet rs = st.executeQuery("SELECT code_hash, remark FROM medical_contract_registry WHERE contract_address = '" + V2 + "'")) {
            rs.next();
            assertEquals("def456", rs.getString(1));
            assertEquals("v2 deploy rerun", rs.getString(2));
        }
    }

    @Test
    void rerunNeverOverwritesRoleAfterSwitchOrRollback() throws Exception {
        V2RegistryRegistrar.ensureV2Preparing(conn, 1, V2, "abc123", "0xtx1", "v2");
        try (Statement st = conn.createStatement()) {
            st.execute("UPDATE medical_contract_registry SET role = 'ACTIVE_WRITE' WHERE contract_address = '" + V1 + "'");
            // 模拟管理员切换：先 demote V1 再升 V2
            st.execute("UPDATE medical_contract_registry SET role = 'READ_ONLY' WHERE contract_address = '" + V1 + "'");
            st.execute("UPDATE medical_contract_registry SET role = 'ACTIVE_WRITE' WHERE contract_address = '" + V2 + "'");
        }
        JSONObject rerun = V2RegistryRegistrar.ensureV2Preparing(conn, 1, V2, "abc123", "0xtx1", "rerun after switch");
        assertEquals("UPDATED", rerun.getString("action"));
        assertEquals("ACTIVE_WRITE", rerun.getString("role"), "脚本重跑不得把管理员已切换的 V2 降回 PREPARING");
        assertEquals("ACTIVE_WRITE", role(V2));
        assertEquals("READ_ONLY", role(V1));
    }

    @Test
    void differentV2AddressIsRejectedNotDuplicated() throws Exception {
        V2RegistryRegistrar.ensureV2Preparing(conn, 1, V2, "abc123", "0xtx1", "v2");
        IllegalStateException ex = assertThrows(IllegalStateException.class,
                () -> V2RegistryRegistrar.ensureV2Preparing(conn, 1, V2_OTHER, "abc123", "0xtx2", "second deploy"));
        assertTrue(ex.getMessage().contains("地址不同"), ex.getMessage());
        assertEquals(1, count("contract_version = 'V2'"));
        assertEquals("ACTIVE_WRITE", role(V1));
    }

    @Test
    void missingFieldsAndBadAddressAreRejected() throws Exception {
        assertThrows(IllegalArgumentException.class, () -> V2RegistryRegistrar.ensureV2Preparing(conn, 1, "0x123", "h", "tx", "r"));
        assertThrows(IllegalArgumentException.class, () -> V2RegistryRegistrar.ensureV2Preparing(conn, 1, V2, "", "tx", "r"));
        assertThrows(IllegalArgumentException.class, () -> V2RegistryRegistrar.ensureV2Preparing(conn, 1, V2, "h", "", "r"));
        assertEquals(1, count("1=1"));
    }

    @Test
    void rollbackSetsV2ReadOnlyAndV1BackToActiveWrite() throws Exception {
        V2RegistryRegistrar.ensureV2Preparing(conn, 1, V2, "abc123", "0xtx1", "v2");
        try (Statement st = conn.createStatement()) {
            st.execute("UPDATE medical_contract_registry SET role = 'READ_ONLY' WHERE contract_address = '" + V1 + "'");
            st.execute("UPDATE medical_contract_registry SET role = 'ACTIVE_WRITE' WHERE contract_address = '" + V2 + "'");
        }
        JSONObject out = V2RegistryRegistrar.rollbackToV1(conn, 1, V1);
        assertEquals(V1, out.getString("activeWrite"));
        assertEquals("READ_ONLY", role(V2), "V2 行保留为 READ_ONLY，历史锚定仍可按地址查询");
        assertEquals("ACTIVE_WRITE", role(V1));
        assertEquals(2, count("1=1"));
    }

    @Test
    void rollbackWithUnknownV1FailsWithoutChangingAnything() throws Exception {
        V2RegistryRegistrar.ensureV2Preparing(conn, 1, V2, "abc123", "0xtx1", "v2");
        assertThrows(IllegalStateException.class,
                () -> V2RegistryRegistrar.rollbackToV1(conn, 1, "0x3333333333333333333333333333333333333333"));
        assertEquals("ACTIVE_WRITE", role(V1));
        assertEquals("PREPARING", role(V2));
    }
}
