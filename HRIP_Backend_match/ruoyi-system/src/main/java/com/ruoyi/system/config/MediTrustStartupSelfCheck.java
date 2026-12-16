package com.ruoyi.system.config;

import java.util.ArrayList;
import java.util.List;

import javax.annotation.PostConstruct;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import com.ruoyi.common.utils.StringUtils;

/**
 * 本地演示/启动自检（#83）：缺少必需配置或依赖时快速失败，并明确列出缺失项。
 *
 * <p>只做“配置/关键依赖存在性”检查，不主动连接链节点（链 SDK 保持懒加载），
 * 避免把“节点未启动但后端可先起来排查”的能力误伤；链可用性由 smoke/运行时校验。
 */
@Component
public class MediTrustStartupSelfCheck {

    private static final Logger log = LoggerFactory.getLogger(MediTrustStartupSelfCheck.class);

    @Value("${meditrust.startup.fail-fast:true}")
    private boolean failFast;

    @Value("${meditrust.demo.local-enabled:false}")
    private boolean localDemoMode;

    @Value("${spring.datasource.druid.master.url:}")
    private String dbUrl;

    @Value("${spring.datasource.druid.master.username:}")
    private String dbUsername;

    @Value("${spring.datasource.druid.master.password:}")
    private String dbPassword;

    @Value("${fisco.nodeList:}")
    private String fiscoNodeList;

    @Value("${fisco.certPath:}")
    private String fiscoCertPath;

    @Value("${fisco.contractAddress.evidence:}")
    private String fiscoEvidenceAddress;

    @Value("${meditrust.evidence.sign-master-key:}")
    private String signMasterKey;

    @Value("${meditrust.record.key:}")
    private String recordKey;

    @Value("${spring.mail.username:}")
    private String mailUsername;

    @Value("${spring.mail.password:}")
    private String mailPassword;

    @Value("${meditrust.security.expose-verification-code:false}")
    private boolean exposeVerificationCode;

    @PostConstruct
    public void check() {
        if (!failFast) {
            log.warn("MediTrust 启动自检已关闭（meditrust.startup.fail-fast=false），跳过必需配置检查");
            return;
        }
        List<String> missing = new ArrayList<String>();
        require(missing, dbUrl, "spring.datasource.druid.master.url (DB_URL)");
        require(missing, dbUsername, "spring.datasource.druid.master.username (DB_USERNAME)");
        require(missing, dbPassword, "DB_PASSWORD (spring.datasource.druid.master.password)");
        require(missing, fiscoNodeList, "fisco.nodeList (FISCO 节点地址)");
        require(missing, fiscoCertPath, "fisco.certPath (FISCO 证书路径)");
        require(missing, fiscoEvidenceAddress, "FISCO_EVIDENCE_ADDRESS (fisco.contractAddress.evidence)");
        require(missing, signMasterKey, "MEDITRUST_SIGN_MASTER_KEY (meditrust.evidence.sign-master-key)");
        require(missing, recordKey, "MEDITRUST_RECORD_KEY (meditrust.record.key)");

        // local-demo：允许无 SMTP（验证码不真实发送）；非 local-demo 必须配置 SMTP，否则 fail-closed。
        if (!localDemoMode) {
            require(missing, mailUsername, "MAIL_USERNAME (spring.mail.username)");
            require(missing, mailPassword, "MAIL_PASSWORD (spring.mail.password)");
            if (exposeVerificationCode) {
                missing.add("meditrust.security.expose-verification-code=true 仅允许在 local-demo 下显式开启（请同时设置 MEDITRUST_LOCAL_DEMO=true）");
            }
        }

        if (!missing.isEmpty()) {
            StringBuilder sb = new StringBuilder();
            sb.append("MediTrust 启动自检失败：缺少必需配置/依赖（fail-fast）。请补齐后重启：");
            for (String item : missing) {
                sb.append("\n - ").append(item);
            }
            if (localDemoMode) {
                sb.append("\n当前为 local-demo 模式：SMTP 可不配置；验证码回传仅在 MEDITRUST_EXPOSE_VERIFICATION_CODE=true 时生效。");
            }
            throw new IllegalStateException(sb.toString());
        }

        log.info("MediTrust 启动自检通过（localDemoMode={}, exposeVerificationCode={}）",
                localDemoMode, exposeVerificationCode);
    }

    private void require(List<String> missing, String value, String name) {
        if (StringUtils.isBlank(value)) {
            missing.add(name);
        }
    }

    // setters for unit tests
    void setFailFast(boolean failFast) { this.failFast = failFast; }
    void setLocalDemoMode(boolean localDemoMode) { this.localDemoMode = localDemoMode; }
    void setDbUrl(String dbUrl) { this.dbUrl = dbUrl; }
    void setDbUsername(String dbUsername) { this.dbUsername = dbUsername; }
    void setDbPassword(String dbPassword) { this.dbPassword = dbPassword; }
    void setFiscoNodeList(String fiscoNodeList) { this.fiscoNodeList = fiscoNodeList; }
    void setFiscoCertPath(String fiscoCertPath) { this.fiscoCertPath = fiscoCertPath; }
    void setFiscoEvidenceAddress(String fiscoEvidenceAddress) { this.fiscoEvidenceAddress = fiscoEvidenceAddress; }
    void setSignMasterKey(String signMasterKey) { this.signMasterKey = signMasterKey; }
    void setRecordKey(String recordKey) { this.recordKey = recordKey; }
    void setMailUsername(String mailUsername) { this.mailUsername = mailUsername; }
    void setMailPassword(String mailPassword) { this.mailPassword = mailPassword; }
    void setExposeVerificationCode(boolean exposeVerificationCode) { this.exposeVerificationCode = exposeVerificationCode; }
}
