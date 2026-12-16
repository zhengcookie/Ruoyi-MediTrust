package com.ruoyi.system.service.impl;

import com.alibaba.fastjson2.JSONObject;
import com.ruoyi.common.core.domain.entity.SysUser;
import com.ruoyi.common.constant.HttpStatus;
import com.ruoyi.common.exception.ServiceException;
import com.ruoyi.common.utils.SecurityUtils;
import com.ruoyi.common.utils.StringUtils;
import com.ruoyi.system.contract.MedicalPlatform;
import com.ruoyi.system.domain.Appointments;
import com.ruoyi.system.domain.Department;
import com.ruoyi.system.domain.Hospital;
import com.ruoyi.system.domain.Info;
import com.ruoyi.system.domain.MedicalRecord;
import com.ruoyi.system.domain.MedicalRecordAuthorization;
import com.ruoyi.system.domain.MedicalRecordEvidence;
import com.ruoyi.system.domain.MedicalRecordVersion;
import com.ruoyi.system.domain.MedicalActor;
import com.ruoyi.system.domain.MedicalUserProfile;
import com.ruoyi.system.mapper.AppointmentsMapper;
import com.ruoyi.system.mapper.DepartmentMapper;
import com.ruoyi.system.mapper.HospitalMapper;
import com.ruoyi.system.mapper.InfoMapper;
import com.ruoyi.system.mapper.MedicalRecordAuthorizationMapper;
import com.ruoyi.system.mapper.MedicalRecordEvidenceMapper;
import com.ruoyi.system.domain.MedicalAuditLog;
import com.ruoyi.system.mapper.MedicalAuditLogMapper;
import com.ruoyi.system.mapper.MedicalRecordMapper;
import com.ruoyi.system.mapper.MedicalRecordVersionMapper;
import com.ruoyi.system.mapper.MedicalUserProfileMapper;
import com.ruoyi.system.mapper.SysUserMapper;
import com.ruoyi.system.service.IBlockService;
import com.ruoyi.system.service.IMedicalIdentityService;
import com.ruoyi.system.service.MedicalAccessPolicy;
import com.ruoyi.system.service.MedicalActorResolver;
import com.ruoyi.system.service.MedicalAuditService;
import com.ruoyi.system.service.MedicalRecordEvidenceService;
import com.ruoyi.system.service.MedicalRecordHasher;
import com.ruoyi.system.service.VerificationCodeService;

import org.fisco.bcos.sdk.abi.datatypes.generated.tuples.generated.*;
import org.fisco.bcos.sdk.client.Client;
import org.fisco.bcos.sdk.client.protocol.response.BcosBlock;
import org.fisco.bcos.sdk.client.protocol.response.TotalTransactionCount;
import org.fisco.bcos.sdk.crypto.keypair.CryptoKeyPair;
import org.fisco.bcos.sdk.model.TransactionReceipt;
import org.fisco.bcos.sdk.transaction.model.exception.ContractException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Lazy;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import javax.annotation.Resource;
import java.math.BigInteger;
import java.util.*;

/**
 * 医疗业务服务实现。
 *
 * <p>T1 的两个根本性改动：
 * <ol>
 *   <li><b>身份只从 token 来</b>：任何方法都不再相信调用方传入的 userId；
 *       当前执行者由 {@link MedicalActorResolver#current()} 解析（issue #61 的唯一身份缝），
 *       归属判定集中在 {@link MedicalAccessPolicy}，判权只认 sys_user_id。</li>
 *   <li><b>数据库是业务事实来源</b>：登录凭据、预约、病历的读写都先落到 MySQL；
 *       链上调用退化为「尽力而为」的存证动作（T3 会替换为正式的 Evidence 网关），
 *       链不可用不再让用户完全无法登录/查看自己的数据。</li>
 * </ol>
 */
@Service
public class BlockServiceImpl implements IBlockService {

    private static final Logger log = LoggerFactory.getLogger(BlockServiceImpl.class);

    private static final int CODE_OK = 200;
    private static final int USER_TYPE_PATIENT = 1;
    private static final int USER_TYPE_DOCTOR = 2;
    private static final int USER_TYPE_ADMIN = 3;
    private static final int CODE_BAD_REQUEST = 400;
    private static final int CODE_UNAUTHORIZED = 401;
    private static final int CODE_FORBIDDEN = 403;
    private static final int CODE_NOT_FOUND = 404;
    /** 机构字典状态：0 正常 1 停用（med_hospital.status / med_department.status） */
    private static final String DICTIONARY_STATUS_ENABLED = "0";
    private static final String DICTIONARY_STATUS_DISABLED = "1";

    @Resource
    private AppointmentsMapper appointmentsMapper;
    @Resource
    private InfoMapper infoMapper;
    @Resource
    private MedicalRecordMapper medicalRecordMapper;
    @Resource
    private MedicalUserProfileMapper profileMapper;
    @Resource
    private SysUserMapper sysUserMapper;
    /** 仅用于开户 provisioning（注册）与登录适配器的 SysUser 装载，不再用于读「当前身份」 */
    @Resource
    private IMedicalIdentityService identityService;
    @Resource
    private MedicalActorResolver actorResolver;
    @Resource
    private VerificationCodeService verificationCodeService;
    @Resource
    private MedicalAuditService auditService;
    @Resource
    private HospitalMapper hospitalMapper;
    @Resource
    private DepartmentMapper departmentMapper;
    @Resource
    private MedicalRecordAuthorizationMapper authorizationMapper;
    @Resource
    private MedicalRecordVersionMapper versionMapper;
    @Resource
    private MedicalRecordEvidenceService evidenceService;
    @Resource
    private MedicalRecordEvidenceMapper evidenceMapper;
    @Resource
    private MedicalAuditLogMapper auditLogMapper;

    @Autowired
    @Lazy
    private Client client;
    @Autowired
    @Lazy
    private CryptoKeyPair cryptoKeyPair;
    @Value("${fisco.contractAddress.asset}")
    private String contractAddress;

    // ------------------------------------------------------------------
    // 注册 / 登录 / 验证码 / 改密
    // ------------------------------------------------------------------

    @Override
    public JSONObject register(Info info, String code) {
        JSONObject outPut = new JSONObject();
        // 自注册只允许患者/医生：管理员角色不能通过公开接口获得，否则任何人可自封超管
        if (info != null && info.getUserType() != null
                && info.getUserType().intValue() == USER_TYPE_ADMIN) {
            auditService.accessDenied("anonymous", "register-admin", "拒绝自注册管理员");
            outPut.put("code", CODE_FORBIDDEN);
            outPut.put("msg", "不允许注册管理员账号");
            return outPut;
        }
        if (info == null || info.getUserType() == null
                || (info.getUserType().intValue() != USER_TYPE_PATIENT
                    && info.getUserType().intValue() != USER_TYPE_DOCTOR)) {
            outPut.put("code", CODE_BAD_REQUEST);
            outPut.put("msg", "用户类型不合法");
            return outPut;
        }
        if (!isAcceptablePassword(info.getPassword())) {
            outPut.put("code", CODE_BAD_REQUEST);
            outPut.put("msg", "密码需为 8-32 位且同时包含字母和数字");
            return outPut;
        }
        if (StringUtils.isBlank(info.getEmail())) {
            outPut.put("code", CODE_BAD_REQUEST);
            outPut.put("msg", "邮箱不能为空");
            return outPut;
        }
        // 注册同样必须服务端校验验证码：前端本地比对等于没有校验
        if (!verificationCodeService.verify(info.getEmail(), code)) {
            auditService.accessDenied("anonymous", "register", "验证码校验失败");
            outPut.put("code", CODE_BAD_REQUEST);
            outPut.put("msg", "验证码错误或已过期");
            return outPut;
        }
        try {
            MedicalPlatform medicalPlatform = MedicalPlatform.load(contractAddress, client, cryptoKeyPair);
            // Convert UserType from String to BigInteger
            TransactionReceipt receipt = medicalPlatform.register(
                    info.getName(),
                    info.getGender(),
                    info.getAge(),
                    info.getUserType(),
                    info.getEmail());
            if (receipt == null || !receipt.isStatusOK()) {
                outPut.put("code", CODE_BAD_REQUEST);
                outPut.put("msg", "用户创建失败! 链上存证未成功");
                return outPut;
            }
            // ID 必须与链上同源：login 用链上 userId 作为 info 表主键查库，
            // 若这里让 MySQL AUTO_INCREMENT 自己发号，两侧序号必然错位。
            BigInteger chainUserId = resolveChainUserId(medicalPlatform, receipt, info.getName());
            if (chainUserId == null) {
                outPut.put("code", CODE_BAD_REQUEST);
                outPut.put("msg", "用户创建失败! 无法获取链上用户ID");
                return outPut;
            }
            info.setId(chainUserId.longValue());
            // 落库前加密：此前明文存储，是独立的安全缺陷
            if (StringUtils.isNotBlank(info.getPassword())) {
                info.setPassword(SecurityUtils.encryptPassword(info.getPassword()));
            }
            infoMapper.insertInfo(info);
            // issue #61：认证主体在注册时一次性开好（provisioning），不再依赖「首次登录隐式绑定」。
            // 失败必须回滚 info 行——否则会留下「能查到自己、却永远登录不了」的半成品账号。
            try {
                MedicalUserProfile profile = identityService.bindAccount(info);
                provisionLoginAlias(profile, info);
            } catch (Exception bindEx) {
                log.error("注册后建立医疗认证身份失败，回滚 info 行: infoId={}", info.getId(), bindEx);
                try {
                    infoMapper.deleteInfoById(info.getId());
                } catch (Exception rollbackEx) {
                    log.error("回滚 info 行失败，需人工核对: infoId={}", info.getId(), rollbackEx);
                }
                outPut.put("code", CODE_BAD_REQUEST);
                outPut.put("msg", "用户创建失败：认证身份初始化失败，请稍后重试");
                return outPut;
            }
            outPut.put("code", CODE_OK);
            outPut.put("msg", "用户创建成功!");
            return outPut;
        } catch (Exception e) {
            log.error("用户注册失败", e);
            outPut.put("code", CODE_BAD_REQUEST);
            outPut.put("msg", "用户创建失败!");
            return outPut;
        }
    }

    /**
     * 写入认证定位别名（issue #61）。
     *
     * <p>两个字段用途严格分离：
     * <ul>
     *   <li>{@code chainIdentityName}：链上身份名快照，只用于审计与展示；</li>
     *   <li>{@code legacyLoginName}：受控回填的<b>唯一</b>登录别名，仅用于认证阶段把「医疗登录名」
     *       定位到 sys_user。写入前提：非空、长度 ≤ 30、不与任何 sys_user.user_name 冲突、
     *       且未被其它档案占用。授权永远走 sys_user_id，别名绝不参与判权。</li>
     * </ul>
     */
    private void provisionLoginAlias(MedicalUserProfile profile, Info info) {
        if (profile == null || profile.getSysUserId() == null || info == null) {
            return;
        }
        profile.setChainIdentityName(info.getName());
        String candidate = StringUtils.isBlank(info.getName()) ? null : info.getName().trim();
        if (candidate != null && candidate.length() <= 30
                && (StringUtils.isBlank(profile.getLegacyLoginName()) || candidate.equals(profile.getLegacyLoginName()))
                && sysUserMapper.selectUserByUserName(candidate) == null) {
            MedicalUserProfile occupied = profileMapper.selectByLegacyLoginName(candidate);
            if (occupied == null || profile.getSysUserId().equals(occupied.getSysUserId())) {
                profile.setLegacyLoginName(candidate);
            }
        }
        profileMapper.updateProfile(profile);
    }

    /**
     * 解析链上为本次注册分配的 userId。
     * 优先取合约 register 返回的交易回执中的 UserRegistered 事件（userId 为 indexed 参数），
     * 事件缺失时退回按用户名查询链上 getUserId。
     */
    private BigInteger resolveChainUserId(MedicalPlatform medicalPlatform, TransactionReceipt receipt, String userName) {
        try {
            List<MedicalPlatform.UserRegisteredEventResponse> events =
                    medicalPlatform.getUserRegisteredEvents(receipt);
            if (events != null && !events.isEmpty() && events.get(0).userId != null) {
                return events.get(0).userId;
            }
        } catch (Exception e) {
            // 事件解析失败不致命，下面退回按用户名查询
            log.warn("解析 UserRegistered 事件失败，退回按用户名查询链上 ID", e);
        }
        try {
            BigInteger id = medicalPlatform.getUserId(userName);
            // 合约里查不到的账号返回 0
            return (id == null || BigInteger.ZERO.equals(id)) ? null : id;
        } catch (Exception e) {
            log.warn("按用户名查询链上 ID 失败", e);
            return null;
        }
    }

    /** 密码强度：长度 8-32，且字母与数字都要有（不引入额外依赖，规则集中在此一处） */
    private boolean isAcceptablePassword(String password) {
        if (StringUtils.isBlank(password) || password.length() < 8 || password.length() > 32) {
            return false;
        }
        boolean hasLetter = false;
        boolean hasDigit = false;
        for (char c : password.toCharArray()) {
            if (Character.isLetter(c)) {
                hasLetter = true;
            } else if (Character.isDigit(c)) {
                hasDigit = true;
            }
        }
        return hasLetter && hasDigit;
    }

    /**
     * 校验密码，并在命中存量明文时自动升级为 BCrypt。
     *
     * <p>迁移策略：历史数据是明文，直接改成只认 BCrypt 会把所有存量用户锁在门外。
     * 因此这里「BCrypt 优先，明文兜底」，明文校验成功后立刻回写哈希——
     * 用户无需任何操作，下一次登录起就走哈希比对。
     *
     * @return 校验是否通过
     */
    private boolean verifyAndUpgradePassword(Info info, String rawPassword) {
        String stored = info.getPassword();
        if (StringUtils.isBlank(stored)) {
            return false;
        }
        // BCrypt 哈希以 $2a$/$2b$/$2y$ 开头且长度为 60
        boolean looksHashed = stored.startsWith("$2a$") || stored.startsWith("$2b$") || stored.startsWith("$2y$");
        if (looksHashed) {
            return SecurityUtils.matchesPassword(rawPassword, stored);
        }
        // 存量明文：比对通过后升级
        if (stored.equals(rawPassword)) {
            try {
                info.setPassword(SecurityUtils.encryptPassword(rawPassword));
                infoMapper.updateInfo(info);
                auditService.passwordUpgraded(info.getName());
                log.warn("存量明文密码已升级为 BCrypt: infoId={}", info.getId());
            } catch (Exception e) {
                // 升级失败不影响本次登录
                log.warn("明文密码升级为 BCrypt 失败: userId={}", info.getId(), e);
            }
            return true;
        }
        return false;
    }

    @Override
    public JSONObject login(String userName, BigInteger userType, String password) {
        JSONObject outPut = new JSONObject();
        if (StringUtils.isBlank(userName) || StringUtils.isBlank(password)) {
            outPut.put("code", CODE_UNAUTHORIZED);
            outPut.put("msg", "用户名或密码错误");
            return outPut;
        }
        // 以数据库为准校验凭据，链不可用不影响登录
        Info dbAccount = findAccountByName(userName, userType);
        if (dbAccount != null) {
            if (!verifyAndUpgradePassword(dbAccount, password)) {
                auditService.login(userName, roleOf(dbAccount), false);
                outPut.put("code", CODE_UNAUTHORIZED);
                outPut.put("msg", "用户名或密码错误");
                return outPut;
            }
            auditService.login(userName, roleOf(dbAccount), true);
            return fillLoginResult(outPut, dbAccount);
        }
        // 历史兼容：库内没有该用户名时，退回「链上 ID → info 主键」的旧定位方式
        return loginViaChainFallback(userName, userType, password, outPut);
    }

    private JSONObject loginViaChainFallback(String userName, BigInteger userType, String password, JSONObject outPut) {
        try {
            MedicalPlatform medicalPlatform = MedicalPlatform.load(contractAddress, client, cryptoKeyPair);
            BigInteger userId = medicalPlatform.getUserId(userName);
            if (userId == null || BigInteger.ZERO.equals(userId)) {
                outPut.put("code", CODE_UNAUTHORIZED);
                outPut.put("msg", "用户名或密码错误");
                return outPut;
            }
            Tuple7<BigInteger, String, String, BigInteger, BigInteger, String, String> accountInfo =
                    medicalPlatform.users(userId);
            Info info = infoMapper.selectInfoById(userId.longValue());
            if (info == null) {
                outPut.put("code", CODE_UNAUTHORIZED);
                outPut.put("msg", "用户名或密码错误");
                return outPut;
            }
            boolean passwordOk = verifyAndUpgradePassword(info, password);
            if (info.getName().equals(userName) && passwordOk && userType != null
                    && userType.equals(accountInfo.getValue5())) {
                outPut.put("code", CODE_OK);
                outPut.put("msg", "用户登录成功");
                outPut.put("id", accountInfo.getValue1());
                outPut.put("name", accountInfo.getValue2());
                outPut.put("gender", accountInfo.getValue3());
                outPut.put("age", accountInfo.getValue4());
                outPut.put("userType", accountInfo.getValue5());
                outPut.put("address", accountInfo.getValue6());
                outPut.put("email", accountInfo.getValue7());
                outPut.put("avatar", info.getAvatar());
                auditService.login(userName, roleOf(info), true);
                return outPut;
            }
            auditService.login(userName, roleOf(info), false);
            outPut.put("code", CODE_UNAUTHORIZED);
            outPut.put("msg", "用户名或密码错误");
            return outPut;
        } catch (Exception e) {
            // 链不可用时也绝不能把 500 抛给登录页
            log.warn("链上回退登录失败: userName={}", userName, e);
            outPut.put("code", CODE_UNAUTHORIZED);
            outPut.put("msg", "用户名或密码错误");
            return outPut;
        }
    }

    private JSONObject fillLoginResult(JSONObject outPut, Info account) {
        outPut.put("code", CODE_OK);
        outPut.put("msg", "用户登录成功");
        outPut.put("id", account.getId());
        outPut.put("name", account.getName());
        outPut.put("gender", account.getGender());
        outPut.put("age", account.getAge());
        outPut.put("userType", account.getUserType());
        outPut.put("email", account.getEmail());
        outPut.put("avatar", account.getAvatar());
        MedicalUserProfile legacyProfile = profileMapper.selectByInfoId(account.getId());
        outPut.put("address", legacyProfile != null && legacyProfile.getChainAddress() != null
                ? legacyProfile.getChainAddress() : "");
        return outPut;
    }

    /** 按姓名（精确）+ 用户类型查医疗账号；查不到返回 null */
    private Info findAccountByName(String userName, BigInteger userType) {
        Info query = new Info();
        query.setName(userName);
        if (userType != null) {
            query.setUserType(userType);
        }
        List<Info> candidates = infoMapper.selectInfoList(query);
        if (candidates == null) {
            return null;
        }
        for (Info candidate : candidates) {
            if (userName.equals(candidate.getName())
                    && (userType == null || userType.equals(candidate.getUserType()))) {
                return candidate;
            }
        }
        return null;
    }

    private String roleOf(Info account) {
        if (account == null || account.getUserType() == null) {
            return MedicalAccessPolicy.ROLE_PATIENT;
        }
        int type = account.getUserType().intValue();
        if (type == 2) {
            return MedicalAccessPolicy.ROLE_DOCTOR;
        }
        if (type == 3) {
            return MedicalAccessPolicy.ROLE_ADMIN;
        }
        return MedicalAccessPolicy.ROLE_PATIENT;
    }

    @Override
    public JSONObject sendCode(String email) {
        JSONObject outPut = new JSONObject();
        if (StringUtils.isBlank(email)) {
            outPut.put("code", CODE_BAD_REQUEST);
            outPut.put("msg", "邮箱不能为空");
            return outPut;
        }
        try {
            String code = verificationCodeService.issue(email);
            outPut.put("code", CODE_OK);
            outPut.put("msg", "验证码已发送至 " + VerificationCodeService.maskEmail(email));
            // CODE-01：默认不把验证码写回响应；仅本地/演示环境显式开启时才回传
            if (verificationCodeService.isExposeEnabled()) {
                outPut.put("verificationCode", code);
            }
            return outPut;
        } catch (ServiceException se) {
            outPut.put("code", CODE_BAD_REQUEST);
            outPut.put("msg", se.getMessage());
            return outPut;
        } catch (Exception e) {
            log.error("发送验证码失败: email={}", VerificationCodeService.maskEmail(email), e);
            outPut.put("code", CODE_BAD_REQUEST);
            outPut.put("msg", "验证码发送失败，请稍后再试");
            return outPut;
        }
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public JSONObject forgetPassword(String userName, BigInteger userType, String code, String password) {
        JSONObject outPut = new JSONObject();
        if (StringUtils.isBlank(userName) || StringUtils.isBlank(code) || StringUtils.isBlank(password)) {
            outPut.put("code", CODE_BAD_REQUEST);
            outPut.put("msg", "用户名、验证码与新密码均不能为空");
            return outPut;
        }
        Info account = findAccountByName(userName, userType);
        // 统一失败文案，避免通过返回差异枚举账号
        if (account == null || StringUtils.isBlank(account.getEmail())
                || !verificationCodeService.verify(account.getEmail(), code)) {
            auditService.passwordReset(userName, false);
            outPut.put("code", CODE_BAD_REQUEST);
            outPut.put("msg", "验证码错误或已过期");
            return outPut;
        }
        String hashed = SecurityUtils.encryptPassword(password);
        Info update = new Info();
        update.setId(account.getId());
        update.setPassword(hashed);
        infoMapper.updateInfo(update);
        // 认证主体（sys_user）同步密码，避免两处凭据漂移
        MedicalUserProfile legacyProfile = profileMapper.selectByInfoId(account.getId());
        if (legacyProfile != null) {
            SysUser sysUser = new SysUser();
            sysUser.setUserId(legacyProfile.getSysUserId());
            sysUser.setPassword(hashed);
            sysUser.setUpdateBy("system");
            sysUser.setUpdateTime(new Date());
            sysUserMapper.updateUser(sysUser);
        }
        auditService.passwordReset(userName, true);
        outPut.put("code", CODE_OK);
        outPut.put("msg", "密码重置成功");
        return outPut;
    }

    // ------------------------------------------------------------------
    // 档案
    // ------------------------------------------------------------------

    @Override
    public JSONObject getInfo() {
        JSONObject outPut = new JSONObject();
        MedicalActor actor = actorResolver.current();
        Info info = infoMapper.selectInfoById(actor.getInfoId());
        if (info == null) {
            outPut.put("code", CODE_NOT_FOUND);
            outPut.put("msg", "获取数据失败! 用户信息不存在");
            return outPut;
        }
        outPut.put("id", info.getId());
        outPut.put("name", info.getName());
        outPut.put("gender", info.getGender());
        outPut.put("age", info.getAge());
        outPut.put("userType", info.getUserType());
        outPut.put("email", info.getEmail());
        outPut.put("avatar", info.getAvatar());
        outPut.put("address", actor.getChainAddress() == null ? "" : actor.getChainAddress());
        outPut.put("medicalRole", actor.getMedicalRole());
        outPut.put("code", CODE_OK);
        outPut.put("msg", "获取数据成功!");
        return outPut;
    }

    @Override
    public JSONObject updateInfo(Info info) {
        JSONObject outPut = new JSONObject();
        MedicalActor actor = actorResolver.current();
        Info current = infoMapper.selectInfoById(actor.getInfoId());
        if (current == null) {
            outPut.put("code", CODE_NOT_FOUND);
            outPut.put("msg", "用户信息不存在");
            return outPut;
        }
        if (info == null) {
            outPut.put("code", CODE_BAD_REQUEST);
            outPut.put("msg", "用户信息更新失败!");
            return outPut;
        }
        // 白名单：只允许改展示类字段；id / name / password / userType 一律忽略，
        // 防止通过改姓名绕过基于姓名的归属校验，或直接改角色提权。
        Info update = new Info();
        update.setId(current.getId());
        update.setGender(StringUtils.isNotBlank(info.getGender()) ? info.getGender() : null);
        update.setAge(info.getAge() != null ? info.getAge() : null);
        update.setEmail(StringUtils.isNotBlank(info.getEmail()) ? info.getEmail() : null);
        update.setAvatar(StringUtils.isNotBlank(info.getAvatar()) ? info.getAvatar() : null);
        infoMapper.updateInfo(update);

        // 档案快照与链上信息尽力同步（链不可用不阻断资料修改）
        try {
            MedicalPlatform medicalPlatform = MedicalPlatform.load(contractAddress, client, cryptoKeyPair);
            medicalPlatform.updateUser(BigInteger.valueOf(current.getId()), current.getName(),
                    update.getGender() != null ? update.getGender() : current.getGender(),
                    update.getAge() != null ? update.getAge() : current.getAge(),
                    update.getEmail() != null ? update.getEmail() : current.getEmail());
        } catch (Exception e) {
            log.warn("链上用户资料同步失败（本地已更新）: infoId={}", current.getId(), e);
        }
        outPut.put("code", CODE_OK);
        outPut.put("msg", "用户信息更新成功!");
        return outPut;
    }

    // ------------------------------------------------------------------
    // 名单
    // ------------------------------------------------------------------

    @Override
    public List<JSONObject> getAllDoctorsName() {
        return listAccountsByUserType(BigInteger.valueOf(2), true);
    }

    @Override
    public List<JSONObject> getAllPatientsName() {
        return listAccountsByUserType(BigInteger.ONE, false);
    }

    private List<JSONObject> listAccountsByUserType(BigInteger userType, boolean doctorShape) {
        List<JSONObject> result = new ArrayList<>();
        Info query = new Info();
        query.setUserType(userType);
        List<Info> accounts = infoMapper.selectInfoList(query);
        if (accounts == null) {
            return result;
        }
        for (Info account : accounts) {
            JSONObject item = new JSONObject();
            if (doctorShape) {
                item.put("doctorId", account.getId());
                item.put("doctorName", account.getName());
            } else {
                item.put("patientId", account.getId());
                item.put("patientName", account.getName());
            }
            result.add(item);
        }
        return result;
    }

    @Override
    public List<JSONObject> getPatientsList() {
        List<JSONObject> result = new ArrayList<>();
        MedicalActor actor = actorResolver.current();
        String role = actor.getMedicalRole();
        // 患者只能看到自己；管理员默认不可浏览患者名单（最小权限，禁止全量导出）
        if (MedicalAccessPolicy.ROLE_PATIENT.equals(role)) {
            Info self = infoMapper.selectInfoById(actor.getInfoId());
            if (self != null) {
                result.add(patientItem(self));
            }
            return result;
        }
        if (!MedicalAccessPolicy.ROLE_DOCTOR.equals(role)) {
            auditService.accessDenied(role, actor.getRealName(), "患者名单（管理员默认不可读）");
            return result;
        }
        // 医生只看自己的责任患者：按 T2 稳定 ID 从预约表取，不能按 LIKE 或全量
        List<Long> patientIds = profileMapper.selectPatientInfoIdsByDoctorSysUserId(actor.getSysUserId());
        if (patientIds == null || patientIds.isEmpty()) {
            return result;
        }
        List<Info> accounts = infoMapper.selectInfoByIds(patientIds);
        if (accounts == null) {
            return result;
        }
        auditService.sensitiveView(role, actor.getRealName(), "患者名单");
        for (Info account : accounts) {
            result.add(patientItem(account));
        }
        return result;
    }

    private JSONObject patientItem(Info account) {
        JSONObject item = new JSONObject();
        item.put("userId", account.getId());
        item.put("name", account.getName());
        item.put("gender", account.getGender());
        item.put("age", account.getAge());
        item.put("email", account.getEmail());
        return item;
    }

    // ------------------------------------------------------------------
    // 预约
    // ------------------------------------------------------------------

    @Override
    public JSONObject createAppointment(Appointments appointment) {
        JSONObject outPut = new JSONObject();
        MedicalActor actor = actorResolver.current();
        String role = actor.getMedicalRole();
        Long currentInfoId = actor.getInfoId();
        if (appointment == null) {
            outPut.put("code", CODE_BAD_REQUEST);
            outPut.put("msg", "挂号预约失败");
            return outPut;
        }
        if (MedicalAccessPolicy.ROLE_ADMIN.equals(role)) {
            outPut.put("code", CODE_FORBIDDEN);
            outPut.put("msg", "管理员不参与挂号");
            return outPut;
        }
        if (MedicalAccessPolicy.ROLE_PATIENT.equals(role)) {
            // 患者只能给自己挂号，忽略请求里的 patientId/patientName
            appointment.setPatientId(currentInfoId);
            appointment.setPatientName(actor.getRealName());
        } else if (MedicalAccessPolicy.ROLE_DOCTOR.equals(role)) {
            appointment.setDoctorId(currentInfoId);
            appointment.setDoctorName(actor.getRealName());
        }
        // 兼容旧前端：仍只传姓名时按唯一姓名解析 ID；重名必须显式给 ID
        if (appointment.getPatientId() == null) {
            Info patient = findUniqueAccountByName(appointment.getPatientName(), USER_TYPE_PATIENT);
            if (patient == null) {
                outPut.put("code", CODE_BAD_REQUEST);
                outPut.put("msg", "挂号预约失败：无法唯一确定患者，请提供 patientId");
                return outPut;
            }
            appointment.setPatientId(patient.getId());
            appointment.setPatientName(patient.getName());
        }
        if (appointment.getDoctorId() == null) {
            Info doctor = findUniqueAccountByName(appointment.getDoctorName(), USER_TYPE_DOCTOR);
            if (doctor == null) {
                outPut.put("code", CODE_BAD_REQUEST);
                outPut.put("msg", "挂号预约失败：无法唯一确定医生，请提供 doctorId");
                return outPut;
            }
            appointment.setDoctorId(doctor.getId());
            appointment.setDoctorName(doctor.getName());
        }
        Info patient = infoMapper.selectInfoById(appointment.getPatientId());
        Info doctor = infoMapper.selectInfoById(appointment.getDoctorId());
        if (patient == null || patient.getUserType() == null
                || patient.getUserType().intValue() != USER_TYPE_PATIENT) {
            outPut.put("code", CODE_BAD_REQUEST);
            outPut.put("msg", "挂号预约失败：患者账号不存在或类型错误");
            return outPut;
        }
        if (doctor == null || doctor.getUserType() == null
                || doctor.getUserType().intValue() != USER_TYPE_DOCTOR) {
            outPut.put("code", CODE_BAD_REQUEST);
            outPut.put("msg", "挂号预约失败：医生账号不存在或类型错误");
            return outPut;
        }
        appointment.setPatientName(patient.getName());
        appointment.setDoctorName(doctor.getName());
        // issue #61：归属一律落认证主体（sys_user_id）。legacy infoId 仍需保留给展示/台账，
        // 但两者不再假设相等——档案缺失即拒绝建档，避免写出无法判权的行。
        MedicalUserProfile patientProfile = profileMapper.selectByInfoId(patient.getId());
        MedicalUserProfile doctorProfile = profileMapper.selectByInfoId(doctor.getId());
        if (patientProfile == null || patientProfile.getSysUserId() == null
                || doctorProfile == null || doctorProfile.getSysUserId() == null) {
            outPut.put("code", CODE_BAD_REQUEST);
            outPut.put("msg", "挂号预约失败：患者或医生尚未绑定认证主体");
            return outPut;
        }
        appointment.setPatientSysUserId(patientProfile.getSysUserId());
        appointment.setDoctorSysUserId(doctorProfile.getSysUserId());

        Hospital hospital = resolveHospital(appointment.getHospitalId(), appointment.getHospitalName());
        if (hospital == null) {
            outPut.put("code", CODE_BAD_REQUEST);
            outPut.put("msg", "挂号预约失败：医院不能为空");
            return outPut;
        }
        Department department = resolveDepartment(hospital.getId(), appointment.getDepartmentId(),
                appointment.getDepartment());
        if (department == null) {
            outPut.put("code", CODE_BAD_REQUEST);
            outPut.put("msg", "挂号预约失败：科室不能为空");
            return outPut;
        }
        appointment.setHospitalId(hospital.getId());
        appointment.setHospitalName(hospital.getHospitalName());
        appointment.setDepartmentId(department.getId());
        appointment.setDepartment(department.getDepartmentName());
        appointment.setStatus(Appointments.STATUS_SCHEDULED);
        appointment.setCreateBy(actor.getRealName());

        // 链上存证尽力而为；本地库是业务事实来源
        try {
            MedicalPlatform medicalPlatform = MedicalPlatform.load(contractAddress, client, cryptoKeyPair);
            BigInteger createdAt = BigInteger.valueOf(
                    appointment.getCreatedAt() == null ? System.currentTimeMillis() : appointment.getCreatedAt().getTime());
            TransactionReceipt receipt = medicalPlatform.createAppointment(
                    appointment.getPatientName(), appointment.getDoctorName(),
                    appointment.getHospitalName(), appointment.getDepartment(),
                    appointment.getRemark(), createdAt);
            if (receipt == null || !receipt.isStatusOK()) {
                log.warn("预约链上存证未成功，已写入本地库: patientId={}", appointment.getPatientId());
            }
        } catch (Exception e) {
            log.warn("预约链上存证失败（本地已写入）: {}", e.getMessage());
        }
        appointmentsMapper.insertAppointment(appointment);
        outPut.put("code", CODE_OK);
        outPut.put("msg", "挂号预约成功，请前往挂号预约的科室就诊");
        outPut.put("appointmentId", appointment.getId());
        return outPut;
    }

    /** 按姓名解析唯一账号；查不到或重名都返回 null（重名必须显式给 ID） */
    private Info findUniqueAccountByName(String name, int expectedUserType) {
        if (StringUtils.isBlank(name)) {
            return null;
        }
        Info query = new Info();
        query.setName(name.trim());
        List<Info> matches = infoMapper.selectInfoList(query);
        Info found = null;
        if (matches != null) {
            for (Info candidate : matches) {
                if (!name.trim().equalsIgnoreCase(candidate.getName())) {
                    continue;
                }
                if (candidate.getUserType() == null || candidate.getUserType().intValue() != expectedUserType) {
                    continue;
                }
                if (found != null) {
                    return null;
                }
                found = candidate;
            }
        }
        return found;
    }

    /** 医院解析：优先 ID，其次名称；名称不存在时自动建档（历史自由文本兼容） */
    private Hospital resolveHospital(Long hospitalId, String hospitalName) {
        if (hospitalId != null) {
            return hospitalMapper.selectById(hospitalId);
        }
        if (StringUtils.isBlank(hospitalName)) {
            return null;
        }
        Hospital existing = hospitalMapper.selectByName(hospitalName.trim());
        if (existing != null) {
            return existing;
        }
        Hospital created = new Hospital();
        created.setHospitalName(hospitalName.trim());
        hospitalMapper.insertHospital(created);
        log.info("自动补建医院字典: id={}, name={}", created.getId(), created.getHospitalName());
        return created;
    }

    /** 科室解析：优先 ID，其次 (医院, 名称)；名称不存在时自动建档 */
    private Department resolveDepartment(Long hospitalId, Long departmentId, String departmentName) {
        if (departmentId != null) {
            Department existing = departmentMapper.selectById(departmentId);
            if (existing == null || !hospitalId.equals(existing.getHospitalId())) {
                return null;
            }
            return existing;
        }
        if (StringUtils.isBlank(departmentName)) {
            return null;
        }
        Department existing = departmentMapper.selectByHospitalAndName(hospitalId, departmentName.trim());
        if (existing != null) {
            return existing;
        }
        Department created = new Department();
        created.setHospitalId(hospitalId);
        created.setDepartmentName(departmentName.trim());
        departmentMapper.insertDepartment(created);
        log.info("自动补建科室字典: id={}, hospitalId={}, name={}",
                created.getId(), hospitalId, created.getDepartmentName());
        return created;
    }

    @Override
    public JSONObject updateAppointment(Appointments appointment) {
        JSONObject outPut = new JSONObject();
        MedicalActor actor = actorResolver.current();
        if (appointment == null || appointment.getId() == null) {
            auditService.appointmentStatus(actor.getMedicalRole(), actor.getRealName(), "UPDATE", "appointment:missing", false);
            outPut.put("code", CODE_BAD_REQUEST);
            outPut.put("msg", "更新失败：缺少预约 ID");
            return outPut;
        }
        Appointments existing = appointmentsMapper.selectAppointmentById(appointment.getId());
        JSONObject denied = requireAppointmentAccess(existing, "更新预约");
        if (denied != null) {
            auditService.appointmentStatus(actor.getMedicalRole(), actor.getRealName(), "UPDATE", "appointment:" + appointment.getId(), false);
            return denied;
        }
        Appointments update = new Appointments();
        update.setId(appointment.getId());
        update.setRemark(appointment.getRemark());
        update.setUpdateBy(actor.getRealName());
        if (appointment.getHospitalId() != null || StringUtils.isNotBlank(appointment.getHospitalName())) {
            Hospital hospital = resolveHospital(appointment.getHospitalId(), appointment.getHospitalName());
            if (hospital == null) {
                auditService.appointmentStatus(actor.getMedicalRole(), actor.getRealName(), "UPDATE", "appointment:" + appointment.getId(), false);
                outPut.put("code", CODE_BAD_REQUEST);
                outPut.put("msg", "更新失败：医院无法解析");
                return outPut;
            }
            update.setHospitalId(hospital.getId());
            update.setHospitalName(hospital.getHospitalName());
            appointment.setHospitalName(hospital.getHospitalName());
        }
        if (appointment.getDepartmentId() != null || StringUtils.isNotBlank(appointment.getDepartment())) {
            Long hospitalId = update.getHospitalId() != null ? update.getHospitalId() : existing.getHospitalId();
            if (hospitalId == null) {
                auditService.appointmentStatus(actor.getMedicalRole(), actor.getRealName(), "UPDATE", "appointment:" + appointment.getId(), false);
                outPut.put("code", CODE_BAD_REQUEST);
                outPut.put("msg", "更新失败：缺少医院");
                return outPut;
            }
            Department department = resolveDepartment(hospitalId, appointment.getDepartmentId(),
                    appointment.getDepartment());
            if (department == null) {
                auditService.appointmentStatus(actor.getMedicalRole(), actor.getRealName(), "UPDATE", "appointment:" + appointment.getId(), false);
                outPut.put("code", CODE_BAD_REQUEST);
                outPut.put("msg", "更新失败：科室无法解析");
                return outPut;
            }
            update.setDepartmentId(department.getId());
            update.setDepartment(department.getDepartmentName());
            appointment.setDepartment(department.getDepartmentName());
        }
        try {
            MedicalPlatform medicalPlatform = MedicalPlatform.load(contractAddress, client, cryptoKeyPair);
            medicalPlatform.updateAppointment(BigInteger.valueOf(appointment.getId()),
                    appointment.getHospitalName(), appointment.getDepartment(), appointment.getRemark(),
                    BigInteger.valueOf(System.currentTimeMillis()));
        } catch (Exception e) {
            log.warn("预约更新链上存证失败（本地已更新）: id={}", appointment.getId(), e);
        }
        appointmentsMapper.updateAppointment(update);
        auditService.appointmentStatus(actor.getMedicalRole(), actor.getRealName(), "UPDATE", "appointment:" + appointment.getId(), true);
        outPut.put("code", CODE_OK);
        outPut.put("msg", "更新成功");
        return outPut;
    }

    @Override
    public JSONObject completeAppointment(BigInteger appointmentId) {
        JSONObject outPut = new JSONObject();
        MedicalActor actor = actorResolver.current();
        Appointments existing = appointmentsMapper.selectAppointmentById(appointmentId == null ? null : appointmentId.longValue());
        JSONObject denied = requireAppointmentAccess(existing, "完成预约");
        if (denied != null) {
            auditService.appointmentStatus(actor.getMedicalRole(), actor.getRealName(), "COMPLETE",
                    "appointment:" + appointmentId, false);
            return denied;
        }
        try {
            MedicalPlatform medicalPlatform = MedicalPlatform.load(contractAddress, client, cryptoKeyPair);
            medicalPlatform.completeAppointment(appointmentId);
            appointmentsMapper.updateStatus(appointmentId.longValue(), Appointments.STATUS_COMPLETED,
                    actor.getRealName());
            auditService.appointmentStatus(actor.getMedicalRole(), actor.getRealName(), "COMPLETE",
                    "appointment:" + appointmentId, true);
            outPut.put("code", CODE_OK);
            outPut.put("msg", "完成挂号预约成功");
        } catch (Exception e) {
            log.warn("完成预约链上调用失败: id={}", appointmentId, e);
            auditService.appointmentStatus(actor.getMedicalRole(), actor.getRealName(), "COMPLETE",
                    "appointment:" + appointmentId, false);
            outPut.put("code", CODE_BAD_REQUEST);
            outPut.put("msg", "链上服务不可用，无法完成预约，请稍后重试");
        }
        return outPut;
    }

    @Override
    public JSONObject deleteAppointment(BigInteger appointmentId) {
        JSONObject outPut = new JSONObject();
        MedicalActor actor = actorResolver.current();
        Appointments existing = appointmentsMapper.selectAppointmentById(appointmentId == null ? null : appointmentId.longValue());
        JSONObject denied = requireAppointmentAccess(existing, "取消预约");
        if (denied != null) {
            auditService.appointmentStatus(actor.getMedicalRole(), actor.getRealName(), "CANCEL",
                    "appointment:" + appointmentId, false);
            return denied;
        }
        try {
            MedicalPlatform medicalPlatform = MedicalPlatform.load(contractAddress, client, cryptoKeyPair);
            medicalPlatform.deleteAppointment(appointmentId);
        } catch (Exception e) {
            log.warn("取消预约链上存证失败（本地仍取消留痕）: id={}", appointmentId, e);
        }
        appointmentsMapper.updateStatus(appointmentId.longValue(), Appointments.STATUS_CANCELLED, actor.getRealName());
        auditService.appointmentStatus(actor.getMedicalRole(), actor.getRealName(), "CANCEL",
                "appointment:" + appointmentId, true);
        outPut.put("code", CODE_OK);
        outPut.put("msg", "挂号预约已取消");
        return outPut;
    }

    @Override
    public JSONObject getSickAppointment(BigInteger appointmentId) {
        Appointments existing = appointmentsMapper.selectAppointmentById(appointmentId.longValue());
        JSONObject denied = requireAppointmentAccess(existing, "查看预约");
        if (denied != null) {
            return denied;
        }
        return appointmentToJson(existing);
    }

    @Override
    public List<Object> getAppointmentsList() {
        MedicalActor actor = actorResolver.current();
        String role = actor.getMedicalRole();
        List<Appointments> rows;
        if (MedicalAccessPolicy.ROLE_PATIENT.equals(role)) {
            rows = appointmentsMapper.selectAppointmentsByPatientSysUserId(actor.getSysUserId());
        } else if (MedicalAccessPolicy.ROLE_DOCTOR.equals(role)) {
            rows = appointmentsMapper.selectAppointmentsByDoctorSysUserId(actor.getSysUserId());
        } else {
            // 管理员默认不读就诊正文（Q4 最小权限），只提供统计与元数据
            rows = Collections.emptyList();
        }
        List<Object> outPut = new ArrayList<>();
        if (rows != null) {
            for (Appointments row : rows) {
                outPut.add(appointmentToJson(row));
            }
        }
        return outPut;
    }

    /** 归属校验：查不到 404，越权 403 */
    private JSONObject requireAppointmentAccess(Appointments existing, String action) {
        if (existing == null) {
            JSONObject denied = new JSONObject();
            denied.put("code", CODE_NOT_FOUND);
            denied.put("msg", action + "失败：预约不存在");
            return denied;
        }
        MedicalActor actor = actorResolver.current();
        boolean allowed;
        if ("查看预约".equals(action)) {
            allowed = MedicalAccessPolicy.canViewAppointment(actor.getMedicalRole(), actor.getSysUserId(),
                    existing.getPatientSysUserId(), existing.getDoctorSysUserId());
        } else {
            allowed = MedicalAccessPolicy.canManageAppointment(actor.getMedicalRole(), actor.getSysUserId(),
                    existing.getPatientSysUserId(), existing.getDoctorSysUserId());
        }
        if (!allowed) {
            auditService.accessDenied(actor.getMedicalRole(), actor.getRealName(), "appointment:" + existing.getId());
            JSONObject denied = new JSONObject();
            denied.put("code", CODE_FORBIDDEN);
            denied.put("msg", "无权操作该预约");
            return denied;
        }
        return null;
    }

    private JSONObject appointmentToJson(Appointments row) {
        JSONObject json = new JSONObject();
        json.put("code", CODE_OK);
        json.put("appointmentId", row.getId());
        json.put("patientId", row.getPatientId());
        json.put("doctorId", row.getDoctorId());
        json.put("hospitalId", row.getHospitalId());
        json.put("departmentId", row.getDepartmentId());
        json.put("patientName", row.getPatientName());
        json.put("doctorName", row.getDoctorName());
        json.put("hospitalName", row.getHospitalName());
        json.put("department", row.getDepartment());
        json.put("remark", row.getRemark());
        json.put("status", row.getStatus());
        json.put("createTime", row.getCreatedAt() == null ? null : row.getCreatedAt().getTime());
        json.put("isCompleted", Appointments.STATUS_COMPLETED.equals(row.getStatus()));
        return json;
    }

    // ------------------------------------------------------------------
    // 病历
    // ------------------------------------------------------------------

    @Override
    @Transactional(rollbackFor = Exception.class)
    public JSONObject createMedicalRecord(MedicalRecord medicalRecord) {
        JSONObject outPut = new JSONObject();
        MedicalActor actor = actorResolver.current();
        if (medicalRecord == null) {
            auditService.recordWrite(actor.getMedicalRole(), actor.getRealName(), "CREATE", "record:unknown", false);
            outPut.put("code", CODE_BAD_REQUEST);
            outPut.put("msg", "病历添加失败：参数为空");
            return outPut;
        }
        if (!MedicalAccessPolicy.canCreateMedicalRecord(actor.getMedicalRole(), actor.getSysUserId(),
                actor.getSysUserId())) {
            auditService.accessDenied(actor.getMedicalRole(), actor.getRealName(), "record:create");
            auditService.recordWrite(actor.getMedicalRole(), actor.getRealName(), "CREATE", "record:create", false);
            outPut.put("code", CODE_FORBIDDEN);
            outPut.put("msg", "只有医生可以书写病历");
            return outPut;
        }
        if (medicalRecord.getAppointmentId() == null) {
            auditService.recordWrite(actor.getMedicalRole(), actor.getRealName(), "CREATE", "appointment:missing", false);
            outPut.put("code", CODE_BAD_REQUEST);
            outPut.put("msg", "病历添加失败：必须关联一条有效预约（appointmentId）");
            return outPut;
        }
        Appointments appointment = appointmentsMapper.selectAppointmentById(medicalRecord.getAppointmentId());
        if (appointment == null) {
            auditService.recordWrite(actor.getMedicalRole(), actor.getRealName(), "CREATE",
                    "appointment:" + medicalRecord.getAppointmentId(), false);
            outPut.put("code", CODE_NOT_FOUND);
            outPut.put("msg", "病历添加失败：预约不存在");
            return outPut;
        }
        if (!MedicalAccessPolicy.sameId(actor.getSysUserId(), appointment.getDoctorSysUserId())) {
            auditService.accessDenied(actor.getMedicalRole(), actor.getRealName(),
                    "appointment:" + appointment.getId());
            auditService.recordWrite(actor.getMedicalRole(), actor.getRealName(), "CREATE",
                    "appointment:" + appointment.getId(), false);
            outPut.put("code", CODE_FORBIDDEN);
            outPut.put("msg", "病历添加失败：只能为自己名下的预约书写病历");
            return outPut;
        }
        if (Appointments.STATUS_CANCELLED.equals(appointment.getStatus())) {
            auditService.recordWrite(actor.getMedicalRole(), actor.getRealName(), "CREATE",
                    "appointment:" + appointment.getId(), false);
            outPut.put("code", CODE_BAD_REQUEST);
            outPut.put("msg", "病历添加失败：预约已取消");
            return outPut;
        }
        if (medicalRecordMapper.selectByAppointmentId(appointment.getId()) != null) {
            auditService.recordWrite(actor.getMedicalRole(), actor.getRealName(), "CREATE",
                    "appointment:" + appointment.getId(), false);
            outPut.put("code", CODE_BAD_REQUEST);
            outPut.put("msg", "病历添加失败：该预约已有病历");
            return outPut;
        }

        // 归属与机构一律以预约的稳定 ID 为准，忽略客户端伪造的 ID/姓名
        JSONObject diagnosisError = normalizeDiagnosesForDraft(medicalRecord);
        if (diagnosisError != null) {
            return diagnosisError;
        }

        medicalRecord.setId(null);
        medicalRecord.setPatientId(appointment.getPatientId());
        medicalRecord.setDoctorId(appointment.getDoctorId());
        medicalRecord.setPatientSysUserId(appointment.getPatientSysUserId());
        medicalRecord.setDoctorSysUserId(appointment.getDoctorSysUserId());
        medicalRecord.setHospitalId(appointment.getHospitalId());
        medicalRecord.setDepartmentId(appointment.getDepartmentId());
        medicalRecord.setPatientName(appointment.getPatientName());
        medicalRecord.setDoctorName(appointment.getDoctorName());
        medicalRecord.setHospitalName(appointment.getHospitalName());
        medicalRecord.setDepartment(appointment.getDepartment());
        medicalRecord.setTemplateVersion(resolveTemplateVersionForWrite(medicalRecord.getTemplateVersion()));
        medicalRecord.setStatus(MedicalRecord.STATUS_DRAFT);
        medicalRecord.setVersionNo(1);
        medicalRecord.setContentHash(null);
        medicalRecord.setCreateBy(actor.getRealName());
        medicalRecord.setUpdateBy(actor.getRealName());
        medicalRecord.setCreatedAt(new java.sql.Timestamp(System.currentTimeMillis()));

        try {
            MedicalPlatform medicalPlatform = MedicalPlatform.load(contractAddress, client, cryptoKeyPair);
            BigInteger createdAt = BigInteger.valueOf(medicalRecord.getCreatedAt().getTime());
            TransactionReceipt receipt = medicalPlatform.createMedicalRecord(
                    medicalRecord.getPatientName(), medicalRecord.getDoctorName(),
                    medicalRecord.getHospitalName(), medicalRecord.getDepartment(),
                    medicalRecord.getRegistrationInfo(), medicalRecord.getPastMedicalHistory(),
                    medicalRecord.getCurrentMedicalHistory(), createdAt);
            if (receipt == null || !receipt.isStatusOK()) {
                log.warn("病历链上存证未成功，已写入本地库: patientId={}", medicalRecord.getPatientId());
            }
        } catch (Exception e) {
            log.warn("病历链上存证失败（本地已写入）: {}", e.getMessage());
        }
        medicalRecordMapper.insertMedicalRecord(medicalRecord);
        writeVersion(medicalRecord, MedicalRecordVersion.CHANGE_CREATE, actor.getInfoId());
        auditService.recordWrite(actor.getMedicalRole(), actor.getRealName(), "CREATE", "record:" + medicalRecord.getId(), true);
        outPut.put("msg", "病历添加成功");
        outPut.put("code", CODE_OK);
        outPut.put("recordId", medicalRecord.getId());
        outPut.put("versionNo", medicalRecord.getVersionNo());
        return outPut;
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public JSONObject updateMedicalRecord(MedicalRecord medicalRecord) {
        JSONObject outPut = new JSONObject();
        MedicalActor actor = actorResolver.current();
        if (medicalRecord == null || medicalRecord.getId() == null) {
            auditService.recordWrite(actor.getMedicalRole(), actor.getRealName(), "UPDATE", "record:missing", false);
            outPut.put("code", CODE_BAD_REQUEST);
            outPut.put("msg", "病历信息更新失败：缺少病历 ID");
            return outPut;
        }
        MedicalRecord existing = medicalRecordMapper.selectMedicalRecordById(medicalRecord.getId());
        JSONObject denied = requireMedicalRecordWrite(existing, "UPDATE");
        if (denied != null) {
            return denied;
        }
        JSONObject diagnosisError = normalizeDiagnosesForDraft(medicalRecord);
        if (diagnosisError != null) {
            return diagnosisError;
        }
        // 新写入（含修改旧 DRAFT 产生的新版本）走 v2。
        medicalRecord.setTemplateVersion(resolveTemplateVersionForWrite(medicalRecord.getTemplateVersion()));
        int nextVersion = (existing.getVersionNo() == null ? 1 : existing.getVersionNo()) + 1;
        try {
            MedicalPlatform medicalPlatform = MedicalPlatform.load(contractAddress, client, cryptoKeyPair);
            medicalPlatform.updateMedicalRecord(BigInteger.valueOf(medicalRecord.getId()),
                    existing.getHospitalName(), existing.getDepartment(),
                    medicalRecord.getRegistrationInfo(), medicalRecord.getPastMedicalHistory(),
                    medicalRecord.getCurrentMedicalHistory(),
                    BigInteger.valueOf(System.currentTimeMillis()));
        } catch (Exception e) {
            log.warn("病历更新链上存证失败（本地已更新）: id={}", medicalRecord.getId(), e);
        }
        MedicalRecord update = new MedicalRecord();
        update.setId(medicalRecord.getId());
        update.setRegistrationInfo(medicalRecord.getRegistrationInfo());
        update.setPastMedicalHistory(medicalRecord.getPastMedicalHistory());
        update.setCurrentMedicalHistory(medicalRecord.getCurrentMedicalHistory());
        update.setDiagnoses(medicalRecord.getDiagnoses());
        update.setTemplateVersion(medicalRecord.getTemplateVersion());
        update.setStatus(MedicalRecord.STATUS_DRAFT);
        update.setVersionNo(nextVersion);
        update.setContentHash(null);
        update.setUpdateBy(actor.getRealName());
        medicalRecordMapper.updateMedicalRecord(update);

        // 版本快照取「本次写入后的完整内容」
        if (medicalRecord.getRegistrationInfo() != null) {
            existing.setRegistrationInfo(medicalRecord.getRegistrationInfo());
        }
        if (medicalRecord.getPastMedicalHistory() != null) {
            existing.setPastMedicalHistory(medicalRecord.getPastMedicalHistory());
        }
        if (medicalRecord.getCurrentMedicalHistory() != null) {
            existing.setCurrentMedicalHistory(medicalRecord.getCurrentMedicalHistory());
        }
        if (medicalRecord.getDiagnoses() != null) {
            existing.setDiagnoses(medicalRecord.getDiagnoses());
        }
        if (medicalRecord.getTemplateVersion() != null) {
            existing.setTemplateVersion(medicalRecord.getTemplateVersion());
        } else {
            existing.setTemplateVersion(resolveTemplateVersionForWrite(existing.getTemplateVersion()));
        }
        existing.setVersionNo(nextVersion);
        writeVersion(existing, MedicalRecordVersion.CHANGE_UPDATE, actor.getInfoId());
        auditService.recordWrite(actor.getMedicalRole(), actor.getRealName(), "UPDATE", "record:" + existing.getId(), true);
        outPut.put("msg", "病历信息更新成功");
        outPut.put("code", CODE_OK);
        outPut.put("versionNo", nextVersion);
        return outPut;
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public JSONObject completeMedicalRecord(BigInteger recordId) {
        JSONObject outPut = new JSONObject();
        MedicalActor actor = actorResolver.current();
        MedicalRecord existing = medicalRecordMapper.selectMedicalRecordById(recordId == null ? null : recordId.longValue());
        JSONObject denied = requireMedicalRecordWrite(existing, "COMPLETE");
        if (denied != null) {
            return denied;
        }
        MedicalActor actor = actorResolver.current();
        try {
            normalizeRecordDiagnosesInPlace(existing);
        } catch (IllegalArgumentException ex) {
            return badRequest(ex.getMessage());
        }
        existing.setTemplateVersion(resolveTemplateVersionForWrite(existing.getTemplateVersion()));
        JSONObject diagnosisError = validateDiagnosesForFinalize(existing);
        if (diagnosisError != null) {
            return diagnosisError;
        }
        // 链上失败与本地写失败必须区分：catch 不能太宽把 DB 异常报成“链上不可用”。
        try {
            MedicalPlatform medicalPlatform = MedicalPlatform.load(contractAddress, client, cryptoKeyPair);
            medicalPlatform.completeMedicalRecord(recordId);
        } catch (Exception e) {
            log.warn("完成病历上链失败: id={}", recordId, e);
            auditService.recordWrite(actor.getMedicalRole(), actor.getRealName(), "COMPLETE", "record:" + recordId, false);
            outPut.put("msg", "链上服务不可用，无法完成病历，请稍后重试");
            outPut.put("code", CODE_BAD_REQUEST);
            return outPut;
        }
        // 完成是新写入动作：补齐 v2 字段后落库并生成 v2 版本快照。
        MedicalRecord diagnosisUpdate = new MedicalRecord();
        diagnosisUpdate.setId(existing.getId());
        diagnosisUpdate.setDiagnoses(existing.getDiagnoses());
        diagnosisUpdate.setTemplateVersion(existing.getTemplateVersion());
        diagnosisUpdate.setUpdateBy(actor.getRealName());
        medicalRecordMapper.updateMedicalRecord(diagnosisUpdate);

        int nextVersion = (existing.getVersionNo() == null ? 1 : existing.getVersionNo()) + 1;
        medicalRecordMapper.updateStatus(recordId.longValue(), MedicalRecord.STATUS_COMPLETED, nextVersion,
                null, actor.getRealName());
        existing.setStatus(MedicalRecord.STATUS_COMPLETED);
        existing.setVersionNo(nextVersion);
        writeVersion(existing, MedicalRecordVersion.CHANGE_COMPLETE, actor.getInfoId());
        auditService.recordWrite(actor.getMedicalRole(), actor.getRealName(), "COMPLETE", "record:" + recordId, true);
        outPut.put("msg", "病历信息已完成");
        outPut.put("code", CODE_OK);
        outPut.put("status", MedicalRecord.STATUS_COMPLETED);
        return outPut;
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public JSONObject deleteMedicalRecord(BigInteger recordId) {
        JSONObject outPut = new JSONObject();
        MedicalActor actor = actorResolver.current();
        MedicalRecord existing = medicalRecordMapper.selectMedicalRecordById(recordId == null ? null : recordId.longValue());
        JSONObject denied = requireMedicalRecordWrite(existing, "DELETE");
        if (denied != null) {
            return denied;
        }
        try {
            MedicalPlatform medicalPlatform = MedicalPlatform.load(contractAddress, client, cryptoKeyPair);
            medicalPlatform.deleteMedicalRecord(recordId);
        } catch (Exception e) {
            log.warn("删除病历链上存证失败（本地仍作废留痕）: id={}", recordId, e);
        }
        // T2 起不物理删除：作废也留版本轨迹，避免「删掉就查无此事」
        int nextVersion = (existing.getVersionNo() == null ? 1 : existing.getVersionNo()) + 1;
        medicalRecordMapper.updateStatus(recordId.longValue(), MedicalRecord.STATUS_VOID, nextVersion,
                null, actor.getRealName());
        existing.setStatus(MedicalRecord.STATUS_VOID);
        existing.setVersionNo(nextVersion);
        writeVersion(existing, MedicalRecordVersion.CHANGE_VOID, actor.getInfoId());
        auditService.recordWrite(actor.getMedicalRole(), actor.getRealName(), "DELETE", "record:" + recordId, true);
        outPut.put("msg", "病历信息已作废（保留版本轨迹）");
        outPut.put("code", CODE_OK);
        return outPut;
    }

    @Override
    public List<JSONObject> getMedicalRecordList() {
        MedicalActor actor = actorResolver.current();
        String role = actor.getMedicalRole();
        List<MedicalRecord> rows;
        if (MedicalAccessPolicy.ROLE_PATIENT.equals(role)) {
            rows = medicalRecordMapper.selectByPatientSysUserId(actor.getSysUserId());
        } else if (MedicalAccessPolicy.ROLE_DOCTOR.equals(role)) {
            // 医生默认看自己主治的病历；被患者显式授权的病历也在列表里（只读）
            Map<Long, MedicalRecord> merged = new LinkedHashMap<>();
            List<MedicalRecord> own = medicalRecordMapper.selectByDoctorSysUserId(actor.getSysUserId());
            if (own != null) {
                for (MedicalRecord row : own) {
                    merged.put(row.getId(), row);
                }
            }
            List<MedicalRecord> authorized = medicalRecordMapper.selectAuthorizedByDoctorId(actor.getInfoId());
            if (authorized != null) {
                for (MedicalRecord row : authorized) {
                    merged.putIfAbsent(row.getId(), row);
                }
            }
            rows = new ArrayList<>(merged.values());
        } else {
            rows = Collections.emptyList();
        }
        List<JSONObject> outPut = new ArrayList<>();
        if (rows != null) {
            for (MedicalRecord row : rows) {
                if (MedicalRecord.STATUS_VOID.equals(row.getStatus())) {
                    continue;
                }
                outPut.add(medicalRecordToJson(row, actor));
            }
        }
        return outPut;
    }

    @Override
    public JSONObject getMedicalRecordByIdentityNumber(BigInteger recordId) {
        MedicalRecord existing = medicalRecordMapper.selectMedicalRecordById(recordId.longValue());
        if (existing == null) {
            JSONObject notFound = new JSONObject();
            notFound.put("code", CODE_NOT_FOUND);
            notFound.put("msg", recordId + "病历不存在");
            return notFound;
        }
        if (MedicalRecord.STATUS_VOID.equals(existing.getStatus())) {
            JSONObject voided = new JSONObject();
            voided.put("code", CODE_NOT_FOUND);
            voided.put("msg", "病历已作废，不再提供内容");
            return voided;
        }
        MedicalActor actor = actorResolver.current();
        boolean authorized = authorizationMapper.selectActive(existing.getId(), actor.getInfoId()) != null;
        if (!MedicalAccessPolicy.canViewMedicalRecord(actor.getMedicalRole(), actor.getSysUserId(),
                existing.getPatientSysUserId(), existing.getDoctorSysUserId(), authorized)) {
            auditService.accessDenied(actor.getMedicalRole(), actor.getRealName(), "record:" + recordId);
            JSONObject denied = new JSONObject();
            denied.put("code", CODE_FORBIDDEN);
            denied.put("msg", "无权查看该病历");
            return denied;
        }
        auditService.sensitiveView(actor.getMedicalRole(), actor.getRealName(), "record:" + recordId);
        return medicalRecordToJson(existing, actor);
    }

    private JSONObject requireMedicalRecordWrite(MedicalRecord existing) {
        return requireMedicalRecordWrite(existing, "WRITE");
    }

    private JSONObject requireMedicalRecordWrite(MedicalRecord existing, String operation) {
        MedicalActor actor = actorResolver.current();
        if (existing == null) {
            auditService.recordWrite(actor.getMedicalRole(), actor.getRealName(), operation, "record:missing", false);
            JSONObject denied = new JSONObject();
            denied.put("code", CODE_NOT_FOUND);
            denied.put("msg", "病历不存在");
            return denied;
        }
        if (!MedicalAccessPolicy.canWriteMedicalRecord(actor.getMedicalRole(), actor.getSysUserId(),
                existing.getDoctorSysUserId(), existing.getStatus())) {
            auditService.accessDenied(actor.getMedicalRole(), actor.getRealName(), "record:" + existing.getId());
            auditService.recordWrite(actor.getMedicalRole(), actor.getRealName(), operation, "record:" + existing.getId(), false);
            JSONObject denied = new JSONObject();
            denied.put("code", CODE_FORBIDDEN);
            denied.put("msg", "只有该病历的主治医生可以修改，且仅限草稿状态");
            return denied;
        }
        return null;
    }

    private JSONObject medicalRecordToJson(MedicalRecord row, MedicalActor actor) {
        JSONObject json = new JSONObject();
        json.put("code", CODE_OK);
        json.put("recordId", row.getId());
        json.put("patientId", row.getPatientId());
        json.put("doctorId", row.getDoctorId());
        json.put("hospitalId", row.getHospitalId());
        json.put("departmentId", row.getDepartmentId());
        json.put("appointmentId", row.getAppointmentId());
        json.put("patientName", row.getPatientName());
        json.put("doctorName", row.getDoctorName());
        json.put("hospitalName", row.getHospitalName());
        json.put("department", row.getDepartment());
        json.put("registrationInfo", row.getRegistrationInfo());
        json.put("pastMedicalHistory", row.getPastMedicalHistory());
        json.put("currentMedicalHistory", row.getCurrentMedicalHistory());
        json.put("diagnoses", row.getDiagnoses());
        json.put("templateVersion", row.getTemplateVersion());
        json.put("canonicalVersion", MedicalRecordHasher.resolveCanonicalVersion(row));
        json.put("status", row.getStatus());
        json.put("versionNo", row.getVersionNo());
        json.put("contentHash", row.getContentHash());
        // T3：轻量暴露证据状态（不查链，只查本地证据表）
        try {
            MedicalRecordVersion v = versionMapper.selectByRecordAndVersion(row.getId(), row.getVersionNo());
            if (v != null) {
                json.put("doctorSignature", v.getDoctorSignature());
                if (v.getCanonicalVersion() != null) {
                    json.put("canonicalVersion", v.getCanonicalVersion());
                }
            }
            MedicalRecordEvidence ev = evidenceMapper.selectByRecordAndVersion(row.getId(), row.getVersionNo());
            if (ev != null) {
                json.put("evidenceStatus", ev.getStatus());
                json.put("txHash", ev.getTxHash());
                json.put("blockNumber", ev.getBlockNumber());
                json.put("evidenceTime", ev.getEvidenceTime());
            }
        } catch (Exception ignored) {
            // 不阻断列表
        }
        json.put("createTime", row.getCreatedAt() == null ? null : row.getCreatedAt().getTime());
        json.put("isFilled", !MedicalRecord.STATUS_DRAFT.equals(row.getStatus())
                && !MedicalRecord.STATUS_VOID.equals(row.getStatus()));
        // 是否可写：只有主治医生本人且仍是草稿。患者/被授权医生即使能看也只读。
        json.put("canEdit", MedicalAccessPolicy.canWriteMedicalRecord(actor.getMedicalRole(), actor.getSysUserId(),
                row.getDoctorSysUserId(), row.getStatus()));
        // T3：签署/存证的动作权限同样只认「主治医生本人 + 状态」，由后端算好给前端，
        // 避免前端各自复制一份状态机（复制出来的那份迟早和后端不一致）。
        boolean ownerDoctor = MedicalAccessPolicy.ROLE_DOCTOR.equals(actor.getMedicalRole())
                && MedicalAccessPolicy.sameId(actor.getSysUserId(), row.getDoctorSysUserId());
        String evidenceStatus = json.getString("evidenceStatus");
        json.put("canSign", ownerDoctor && (MedicalRecord.STATUS_COMPLETED.equals(row.getStatus())
                || MedicalRecord.STATUS_SIGNED.equals(row.getStatus())));
        // 已上链存证的版本不再提供「再存证」按钮：一个版本只能有一条链上存证，
        // 只有「已签署但存证失败」才需要重试。
        json.put("canEvidence", ownerDoctor
                && (MedicalRecord.STATUS_SIGNED.equals(row.getStatus())
                    || MedicalRecordEvidence.STATUS_FAILED.equals(evidenceStatus)));
        return json;
    }

    /**
     * 写一份版本快照。
     *
     * <p>T3 起每个版本都带规范化 SHA-256（与签名、链上存证同一口径）：否则「历史版本有没有被改」
     * 无从判断，签署时才发现当前版本那一行没有哈希，签名就只剩在存证表里一份孤证。
     */
    private void writeVersion(MedicalRecord record, String changeType, Long operatorInfoId) {
        MedicalRecordVersion version = new MedicalRecordVersion();
        version.setRecordId(record.getId());
        version.setVersionNo(record.getVersionNo() == null ? 1 : record.getVersionNo());
        int canonicalVersion = MedicalRecordHasher.resolveCanonicalVersion(record);
        version.setCanonicalVersion(canonicalVersion);
        version.setChangeType(changeType);
        version.setSnapshot(snapshotOf(record, canonicalVersion));
        version.setContentHash(MedicalRecordHasher.hash(record, canonicalVersion));
        version.setCreatedBy(operatorInfoId);
        versionMapper.insertVersion(version);
    }

    /** 版本快照内容：v1 保持旧字段；v2 存完整规范化 canonical 输入（含诊断与模板版本）。 */
    private String snapshotOf(MedicalRecord record, int canonicalVersion) {
        JSONObject snapshot = new JSONObject();
        snapshot.put("recordId", record.getId());
        snapshot.put("patientId", record.getPatientId());
        snapshot.put("doctorId", record.getDoctorId());
        snapshot.put("hospitalId", record.getHospitalId());
        snapshot.put("departmentId", record.getDepartmentId());
        snapshot.put("appointmentId", record.getAppointmentId());
        snapshot.put("patientName", record.getPatientName());
        snapshot.put("doctorName", record.getDoctorName());
        snapshot.put("hospitalName", record.getHospitalName());
        snapshot.put("department", record.getDepartment());
        snapshot.put("registrationInfo", record.getRegistrationInfo());
        snapshot.put("pastMedicalHistory", record.getPastMedicalHistory());
        snapshot.put("currentMedicalHistory", record.getCurrentMedicalHistory());
        if (canonicalVersion == MedicalRecordHasher.CANONICAL_V2) {
            snapshot.put("diagnoses", MedicalRecordHasher.normalizeDiagnoses(record.getDiagnoses()));
            snapshot.put("templateVersion", MedicalRecordHasher.normalizeTemplateVersion(record.getTemplateVersion()));
            snapshot.put("canonicalVersion", MedicalRecordHasher.CANONICAL_V2);
        }
        snapshot.put("status", record.getStatus());
        snapshot.put("versionNo", record.getVersionNo());
        return snapshot.toJSONString();
    }

    // ------------------------------------------------------------------
    // 机构字典（T2）：医院/科室从此有稳定 ID，业务表只认 ID + 名称快照
    // ------------------------------------------------------------------

    @Override
    public List<JSONObject> getHospitals() {
        List<JSONObject> outPut = new ArrayList<>();
        List<Hospital> rows = hospitalMapper.selectAll();
        if (rows == null) {
            return outPut;
        }
        for (Hospital row : rows) {
            JSONObject json = new JSONObject();
            json.put("hospitalId", row.getId());
            json.put("hospitalName", row.getHospitalName());
            json.put("hospitalCode", row.getHospitalCode());
            json.put("status", row.getStatus());
            outPut.add(json);
        }
        return outPut;
    }

    @Override
    public List<JSONObject> getDepartments(Long hospitalId) {
        List<JSONObject> outPut = new ArrayList<>();
        if (hospitalId != null) {
            // 科室的 SQL 只过滤 department.status，不看所属医院；停用医院的启用科室
            // 仍会被查出来。患者挂号下拉按医院取科室，所以这里先校验医院本身：
            // 医院不存在或已停用都返回空表（不抛异常，前端按「暂无科室」展示）。
            Hospital hospital = hospitalMapper.selectById(hospitalId);
            if (hospital == null || !DICTIONARY_STATUS_ENABLED.equals(hospital.getStatus())) {
                return outPut;
            }
        }
        List<Department> rows = hospitalId == null
                ? departmentMapper.selectAll() : departmentMapper.selectByHospital(hospitalId);
        if (rows == null) {
            return outPut;
        }
        for (Department row : rows) {
            JSONObject json = new JSONObject();
            json.put("departmentId", row.getId());
            json.put("hospitalId", row.getHospitalId());
            json.put("departmentName", row.getDepartmentName());
            json.put("departmentCode", row.getDepartmentCode());
            json.put("status", row.getStatus());
            outPut.add(json);
        }
        return outPut;
    }

    @Override
    public JSONObject createHospital(Hospital hospital) {
        JSONObject outPut = new JSONObject();
        JSONObject denied = requireAdmin("机构字典维护");
        if (denied != null) {
            return denied;
        }
        if (hospital == null || StringUtils.isBlank(hospital.getHospitalName())) {
            outPut.put("code", CODE_BAD_REQUEST);
            outPut.put("msg", "医院名称不能为空");
            return outPut;
        }
        String name = hospital.getHospitalName().trim();
        if (hospitalMapper.selectByName(name) != null) {
            outPut.put("code", CODE_BAD_REQUEST);
            outPut.put("msg", "医院已存在：" + name);
            return outPut;
        }
        MedicalActor actor = actorResolver.current();
        hospital.setId(null);
        hospital.setHospitalName(name);
        hospital.setStatus(StringUtils.isBlank(hospital.getStatus()) ? "0" : hospital.getStatus());
        hospital.setCreateBy(actor.getRealName());
        hospitalMapper.insertHospital(hospital);
        outPut.put("code", CODE_OK);
        outPut.put("msg", "医院已创建");
        outPut.put("hospitalId", hospital.getId());
        return outPut;
    }

    @Override
    public JSONObject createDepartment(Department department) {
        JSONObject outPut = new JSONObject();
        JSONObject denied = requireAdmin("科室字典维护");
        if (denied != null) {
            return denied;
        }
        if (department == null || department.getHospitalId() == null
                || StringUtils.isBlank(department.getDepartmentName())) {
            outPut.put("code", CODE_BAD_REQUEST);
            outPut.put("msg", "医院与科室名称不能为空");
            return outPut;
        }
        if (hospitalMapper.selectById(department.getHospitalId()) == null) {
            outPut.put("code", CODE_NOT_FOUND);
            outPut.put("msg", "医院不存在");
            return outPut;
        }
        String name = department.getDepartmentName().trim();
        if (departmentMapper.selectByHospitalAndName(department.getHospitalId(), name) != null) {
            outPut.put("code", CODE_BAD_REQUEST);
            outPut.put("msg", "该医院下已存在科室：" + name);
            return outPut;
        }
        MedicalActor actor = actorResolver.current();
        department.setId(null);
        department.setDepartmentName(name);
        department.setStatus(StringUtils.isBlank(department.getStatus()) ? "0" : department.getStatus());
        department.setCreateBy(actor.getRealName());
        departmentMapper.insertDepartment(department);
        outPut.put("code", CODE_OK);
        outPut.put("msg", "科室已创建");
        outPut.put("departmentId", department.getId());
        return outPut;
    }

    // ------------------------------------------------------------------
    // 机构字典维护（T5）：编辑与启停。
    // 停用只改字典行的 status，不动 appointments / medical_record 上的
    // hospital_id / department_id / 名称快照 —— 历史挂号与病历因此不受影响。
    // ------------------------------------------------------------------

    @Override
    public JSONObject updateHospital(Hospital hospital) {
        JSONObject outPut = new JSONObject();
        JSONObject denied = requireAdmin("机构字典维护");
        if (denied != null) {
            return denied;
        }
        if (hospital == null || hospital.getId() == null) {
            outPut.put("code", CODE_BAD_REQUEST);
            outPut.put("msg", "医院ID不能为空");
            return outPut;
        }
        Hospital existing = hospitalMapper.selectById(hospital.getId());
        if (existing == null) {
            outPut.put("code", CODE_NOT_FOUND);
            outPut.put("msg", "医院不存在");
            return outPut;
        }
        String name = existing.getHospitalName();
        if (StringUtils.isNotBlank(hospital.getHospitalName())) {
            name = hospital.getHospitalName().trim();
            Hospital sameName = hospitalMapper.selectByName(name);
            if (sameName != null && !hospital.getId().equals(sameName.getId())) {
                outPut.put("code", CODE_BAD_REQUEST);
                outPut.put("msg", "医院已存在：" + name);
                return outPut;
            }
        }
        MedicalActor actor = actorResolver.current();
        // 只挑编辑范围内的字段：启停走 changeHospitalStatus，避免一个接口两种语义
        Hospital update = new Hospital();
        update.setId(existing.getId());
        update.setHospitalName(name);
        if (hospital.getHospitalCode() != null) {
            update.setHospitalCode(hospital.getHospitalCode().trim());
        }
        if (hospital.getSortNo() != null) {
            update.setSortNo(hospital.getSortNo());
        }
        update.setUpdateBy(actor.getRealName());
        hospitalMapper.updateHospital(update);
        auditService.adminWrite(actor.getMedicalRole(), actor.getRealName(),
                "UPDATE_HOSPITAL", "hospital:" + existing.getId());
        outPut.put("code", CODE_OK);
        outPut.put("msg", "医院已更新");
        outPut.put("hospitalId", existing.getId());
        return outPut;
    }

    @Override
    public JSONObject updateDepartment(Department department) {
        JSONObject outPut = new JSONObject();
        JSONObject denied = requireAdmin("科室字典维护");
        if (denied != null) {
            return denied;
        }
        if (department == null || department.getId() == null) {
            outPut.put("code", CODE_BAD_REQUEST);
            outPut.put("msg", "科室ID不能为空");
            return outPut;
        }
        Department existing = departmentMapper.selectById(department.getId());
        if (existing == null) {
            outPut.put("code", CODE_NOT_FOUND);
            outPut.put("msg", "科室不存在");
            return outPut;
        }
        String name = existing.getDepartmentName();
        if (StringUtils.isNotBlank(department.getDepartmentName())) {
            name = department.getDepartmentName().trim();
            Department sameName = departmentMapper.selectByHospitalAndName(existing.getHospitalId(), name);
            if (sameName != null && !department.getId().equals(sameName.getId())) {
                outPut.put("code", CODE_BAD_REQUEST);
                outPut.put("msg", "该医院下已存在科室：" + name);
                return outPut;
            }
        }
        MedicalActor actor = actorResolver.current();
        Department update = new Department();
        update.setId(existing.getId());
        update.setDepartmentName(name);
        if (department.getDepartmentCode() != null) {
            update.setDepartmentCode(department.getDepartmentCode().trim());
        }
        if (department.getSortNo() != null) {
            update.setSortNo(department.getSortNo());
        }
        update.setUpdateBy(actor.getRealName());
        departmentMapper.updateDepartment(update);
        auditService.adminWrite(actor.getMedicalRole(), actor.getRealName(),
                "UPDATE_DEPARTMENT", "department:" + existing.getId());
        outPut.put("code", CODE_OK);
        outPut.put("msg", "科室已更新");
        outPut.put("departmentId", existing.getId());
        return outPut;
    }

    @Override
    public JSONObject changeHospitalStatus(Long hospitalId, String status) {
        JSONObject outPut = new JSONObject();
        JSONObject denied = requireAdmin("机构字典维护");
        if (denied != null) {
            return denied;
        }
        if (hospitalId == null) {
            outPut.put("code", CODE_BAD_REQUEST);
            outPut.put("msg", "医院ID不能为空");
            return outPut;
        }
        String target = normalizeDictionaryStatus(status);
        if (target == null) {
            outPut.put("code", CODE_BAD_REQUEST);
            outPut.put("msg", "状态只能为 0（启用）或 1（停用）");
            return outPut;
        }
        Hospital existing = hospitalMapper.selectById(hospitalId);
        if (existing == null) {
            outPut.put("code", CODE_NOT_FOUND);
            outPut.put("msg", "医院不存在");
            return outPut;
        }
        // 幂等：已经是目标状态就不再写库，重复点击不会产生第二次更新
        if (target.equals(existing.getStatus())) {
            outPut.put("code", CODE_OK);
            outPut.put("msg", DICTIONARY_STATUS_DISABLED.equals(target) ? "医院已是停用状态" : "医院已是启用状态");
            outPut.put("hospitalId", existing.getId());
            return outPut;
        }
        MedicalActor actor = actorResolver.current();
        Hospital update = new Hospital();
        update.setId(existing.getId());
        update.setStatus(target);
        update.setUpdateBy(actor.getRealName());
        hospitalMapper.updateHospital(update);
        boolean disabled = DICTIONARY_STATUS_DISABLED.equals(target);
        auditService.adminWrite(actor.getMedicalRole(), actor.getRealName(),
                disabled ? "DISABLE_HOSPITAL" : "ENABLE_HOSPITAL", "hospital:" + existing.getId());
        outPut.put("code", CODE_OK);
        outPut.put("msg", disabled ? "医院已停用" : "医院已启用");
        outPut.put("hospitalId", existing.getId());
        outPut.put("status", target);
        return outPut;
    }

    @Override
    public JSONObject changeDepartmentStatus(Long departmentId, String status) {
        JSONObject outPut = new JSONObject();
        JSONObject denied = requireAdmin("科室字典维护");
        if (denied != null) {
            return denied;
        }
        if (departmentId == null) {
            outPut.put("code", CODE_BAD_REQUEST);
            outPut.put("msg", "科室ID不能为空");
            return outPut;
        }
        String target = normalizeDictionaryStatus(status);
        if (target == null) {
            outPut.put("code", CODE_BAD_REQUEST);
            outPut.put("msg", "状态只能为 0（启用）或 1（停用）");
            return outPut;
        }
        Department existing = departmentMapper.selectById(departmentId);
        if (existing == null) {
            outPut.put("code", CODE_NOT_FOUND);
            outPut.put("msg", "科室不存在");
            return outPut;
        }
        if (target.equals(existing.getStatus())) {
            outPut.put("code", CODE_OK);
            outPut.put("msg", DICTIONARY_STATUS_DISABLED.equals(target) ? "科室已是停用状态" : "科室已是启用状态");
            outPut.put("departmentId", existing.getId());
            return outPut;
        }
        MedicalActor actor = actorResolver.current();
        Department update = new Department();
        update.setId(existing.getId());
        update.setStatus(target);
        update.setUpdateBy(actor.getRealName());
        departmentMapper.updateDepartment(update);
        boolean disabled = DICTIONARY_STATUS_DISABLED.equals(target);
        auditService.adminWrite(actor.getMedicalRole(), actor.getRealName(),
                disabled ? "DISABLE_DEPARTMENT" : "ENABLE_DEPARTMENT", "department:" + existing.getId());
        outPut.put("code", CODE_OK);
        outPut.put("msg", disabled ? "科室已停用" : "科室已启用");
        outPut.put("departmentId", existing.getId());
        outPut.put("status", target);
        return outPut;
    }

    /** 启停入参归一化：只接受 0/1，其它（含 null）返回 null 由调用方报 400 */
    private String normalizeDictionaryStatus(String status) {
        if (status == null) {
            return null;
        }
        String trimmed = status.trim();
        if (DICTIONARY_STATUS_ENABLED.equals(trimmed) || DICTIONARY_STATUS_DISABLED.equals(trimmed)) {
            return trimmed;
        }
        return null;
    }

    @Override
    public List<JSONObject> getHospitalsForAdmin() {
        List<JSONObject> outPut = new ArrayList<>();
        JSONObject denied = requireAdmin("机构字典维护");
        if (denied != null) {
            return outPut;
        }
        List<Hospital> rows = hospitalMapper.selectAllIncludingDisabled();
        if (rows == null) {
            return outPut;
        }
        for (Hospital row : rows) {
            JSONObject json = new JSONObject();
            json.put("hospitalId", row.getId());
            json.put("hospitalName", row.getHospitalName());
            json.put("hospitalCode", row.getHospitalCode());
            json.put("status", row.getStatus());
            json.put("sortNo", row.getSortNo());
            outPut.add(json);
        }
        return outPut;
    }

    @Override
    public List<JSONObject> getDepartmentsForAdmin(Long hospitalId) {
        List<JSONObject> outPut = new ArrayList<>();
        JSONObject denied = requireAdmin("科室字典维护");
        if (denied != null) {
            return outPut;
        }
        List<Department> rows = departmentMapper.selectAllIncludingDisabled(hospitalId);
        if (rows == null) {
            return outPut;
        }
        for (Department row : rows) {
            JSONObject json = new JSONObject();
            json.put("departmentId", row.getId());
            json.put("hospitalId", row.getHospitalId());
            json.put("departmentName", row.getDepartmentName());
            json.put("departmentCode", row.getDepartmentCode());
            json.put("status", row.getStatus());
            json.put("sortNo", row.getSortNo());
            outPut.add(json);
        }
        return outPut;
    }

    private JSONObject requireAdmin(String action) {
        MedicalActor actor = actorResolver.current();
        if (!MedicalAccessPolicy.ROLE_ADMIN.equals(actor.getMedicalRole())) {
            auditService.accessDenied(actor.getMedicalRole(), actor.getRealName(), action);
            JSONObject denied = new JSONObject();
            denied.put("code", CODE_FORBIDDEN);
            denied.put("msg", "仅管理员可执行该操作");
            return denied;
        }
        return null;
    }

    // ------------------------------------------------------------------
    // 记录授权（T2 3.1 的最小子集）：默认按治疗关系放行，单条记录再按需授权
    // ------------------------------------------------------------------

    @Override
    @Transactional(rollbackFor = Exception.class)
    public JSONObject authorizeMedicalRecord(Long recordId, Long doctorId, Integer expiresInHours, String reason) {
        JSONObject outPut = new JSONObject();
        MedicalRecord record = medicalRecordMapper.selectMedicalRecordById(recordId);
        if (record == null) {
            outPut.put("code", CODE_NOT_FOUND);
            outPut.put("msg", "病历不存在");
            return outPut;
        }
        MedicalActor actor = actorResolver.current();
        if (!MedicalAccessPolicy.canGrantAuthorization(actor.getMedicalRole(), actor.getSysUserId(),
                record.getPatientSysUserId())) {
            auditService.accessDenied(actor.getMedicalRole(), actor.getRealName(), "record:" + recordId);
            outPut.put("code", CODE_FORBIDDEN);
            outPut.put("msg", "只有该病历的患者本人可以授权");
            return outPut;
        }
        if (doctorId == null) {
            auditService.authorizationChange(actor.getMedicalRole(), actor.getRealName(), "GRANT", "record:" + recordId + "->doctor:null", false);
            outPut.put("code", CODE_BAD_REQUEST);
            outPut.put("msg", "请选择要授权的医生");
            return outPut;
        }
        Info doctor = infoMapper.selectInfoById(doctorId);
        if (doctor == null || doctor.getUserType() == null
                || doctor.getUserType().intValue() != USER_TYPE_DOCTOR) {
            auditService.authorizationChange(actor.getMedicalRole(), actor.getRealName(), "GRANT", "record:" + recordId + "->doctor:" + doctorId, false);
            outPut.put("code", CODE_BAD_REQUEST);
            outPut.put("msg", "被授权账号不是医生");
            return outPut;
        }
        long now = System.currentTimeMillis();
        Date expiresAt = (expiresInHours != null && expiresInHours > 0)
                ? new Date(now + expiresInHours * 3600_000L) : null;

        MedicalRecordAuthorization existing = null;
        List<MedicalRecordAuthorization> rows = authorizationMapper.selectByRecord(recordId);
        if (rows != null) {
            for (MedicalRecordAuthorization row : rows) {
                if (MedicalAccessPolicy.sameId(row.getDoctorId(), doctorId)) {
                    existing = row;
                    break;
                }
            }
        }
        if (existing != null) {
            // 重复授权幂等：重新置为 ACTIVE 并刷新有效期
            existing.setStatus(MedicalRecordAuthorization.STATUS_ACTIVE);
            existing.setGrantedBy(actor.getInfoId());
            existing.setGrantedAt(new Date(now));
            existing.setExpiresAt(expiresAt);
            existing.setRevokedAt(null);
            existing.setReason(reason);
            authorizationMapper.updateAuthorization(existing);
        } else {
            MedicalRecordAuthorization authorization = new MedicalRecordAuthorization();
            authorization.setRecordId(recordId);
            authorization.setPatientId(record.getPatientId());
            authorization.setDoctorId(doctorId);
            authorization.setGrantedBy(actor.getInfoId());
            authorization.setGrantedAt(new Date(now));
            authorization.setExpiresAt(expiresAt);
            authorization.setStatus(MedicalRecordAuthorization.STATUS_ACTIVE);
            authorization.setReason(reason);
            authorizationMapper.insertAuthorization(authorization);
            existing = authorization;
        }
        auditService.authorizationChange(actor.getMedicalRole(), actor.getRealName(), "GRANT",
                "record:" + recordId + "->doctor:" + doctorId, true);
        outPut.put("code", CODE_OK);
        outPut.put("msg", "已授权该医生查看本次病历");
        outPut.put("authorizationId", existing.getId());
        outPut.put("expiresAt", expiresAt == null ? null : expiresAt.getTime());
        return outPut;
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public JSONObject revokeMedicalRecordAuthorization(Long recordId, Long doctorId) {
        JSONObject outPut = new JSONObject();
        MedicalRecord record = medicalRecordMapper.selectMedicalRecordById(recordId);
        if (record == null) {
            outPut.put("code", CODE_NOT_FOUND);
            outPut.put("msg", "病历不存在");
            return outPut;
        }
        MedicalActor actor = actorResolver.current();
        if (!MedicalAccessPolicy.canRevokeAuthorization(actor.getMedicalRole(), actor.getSysUserId(),
                record.getPatientSysUserId())) {
            auditService.accessDenied(actor.getMedicalRole(), actor.getRealName(), "record:" + recordId);
            outPut.put("code", CODE_FORBIDDEN);
            outPut.put("msg", "只有该病历的患者本人可以撤销授权");
            return outPut;
        }
        int affected = authorizationMapper.revoke(recordId, doctorId);
        if (affected <= 0) {
            auditService.authorizationChange(actor.getMedicalRole(), actor.getRealName(), "REVOKE",
                    "record:" + recordId + "->doctor:" + doctorId, false);
            outPut.put("code", CODE_NOT_FOUND);
            outPut.put("msg", "没有可撤销的授权");
            return outPut;
        }
        auditService.authorizationChange(actor.getMedicalRole(), actor.getRealName(), "REVOKE",
                "record:" + recordId + "->doctor:" + doctorId, true);
        outPut.put("code", CODE_OK);
        outPut.put("msg", "授权已撤销");
        return outPut;
    }

    @Override
    public List<JSONObject> getMedicalRecordAuthorizations(Long recordId) {
        List<JSONObject> outPut = new ArrayList<>();
        MedicalRecord record = medicalRecordMapper.selectMedicalRecordById(recordId);
        if (record == null || recordViewDenied(record) != null) {
            return outPut;
        }
        List<MedicalRecordAuthorization> rows = authorizationMapper.selectByRecord(recordId);
        if (rows == null) {
            return outPut;
        }
        List<Long> doctorIds = new ArrayList<>();
        for (MedicalRecordAuthorization row : rows) {
            if (row.getDoctorId() != null && !doctorIds.contains(row.getDoctorId())) {
                doctorIds.add(row.getDoctorId());
            }
        }
        Map<Long, String> doctorNames = new HashMap<>();
        if (!doctorIds.isEmpty()) {
            List<Info> doctors = infoMapper.selectInfoByIds(doctorIds);
            if (doctors != null) {
                for (Info doctor : doctors) {
                    doctorNames.put(doctor.getId(), doctor.getName());
                }
            }
        }
        for (MedicalRecordAuthorization row : rows) {
            JSONObject json = new JSONObject();
            json.put("authorizationId", row.getId());
            json.put("recordId", row.getRecordId());
            json.put("doctorId", row.getDoctorId());
            json.put("doctorName", doctorNames.get(row.getDoctorId()));
            json.put("status", row.getStatus());
            json.put("reason", row.getReason());
            json.put("grantedAt", row.getGrantedAt() == null ? null : row.getGrantedAt().getTime());
            json.put("expiresAt", row.getExpiresAt() == null ? null : row.getExpiresAt().getTime());
            json.put("revokedAt", row.getRevokedAt() == null ? null : row.getRevokedAt().getTime());
            outPut.add(json);
        }
        return outPut;
    }

    @Override
    public JSONObject signMedicalRecord(Long recordId) {
        return evidenceService.signRecord(recordId);
    }

    @Override
    public JSONObject evidenceMedicalRecord(Long recordId) {
        return evidenceService.evidenceRecord(recordId);
    }

    @Override
    public JSONObject verifyMedicalRecord(Long recordId) {
        return evidenceService.verifyRecord(recordId);
    }

    @Override
    public List<JSONObject> getMedicalRecordVersions(Long recordId) {
        List<JSONObject> outPut = new ArrayList<>();
        MedicalRecord record = medicalRecordMapper.selectMedicalRecordById(recordId);
        if (record == null || recordViewDenied(record) != null) {
            return outPut;
        }
        List<MedicalRecordVersion> rows = versionMapper.selectByRecord(recordId);
        if (rows == null) {
            return outPut;
        }
        for (MedicalRecordVersion row : rows) {
            JSONObject json = new JSONObject();
            json.put("versionNo", row.getVersionNo());
            json.put("changeType", row.getChangeType());
            json.put("contentHash", row.getContentHash());
            json.put("doctorSignature", row.getDoctorSignature());
            json.put("canonicalVersion", row.getCanonicalVersion() == null
                    ? MedicalRecordVersion.CANONICAL_V1 : row.getCanonicalVersion());
            json.put("createdBy", row.getCreatedBy());
            json.put("createdAt", row.getCreatedAt() == null ? null : row.getCreatedAt().getTime());
            outPut.add(json);
        }
        return outPut;
    }

    /**
     * 管理员病历元数据视图（T7）。
     *
     * <p>只返回元数据，刻意<b>不</b>复用 {@link #medicalRecordToJson}：
     * 那个投影会带出 registrationInfo / pastMedicalHistory / currentMedicalHistory 与患者姓名。
     * 管理员「病历正文破窗」保持关闭：这里查询的 SQL 本身就不取正文字段。
     */
    @Override
    public List<JSONObject> getMedicalRecordMetadataForAdmin() {
        List<JSONObject> outPut = new ArrayList<>();
        JSONObject denied = requireAdmin("病历元数据视图");
        if (denied != null) {
            return outPut;
        }
        MedicalActor actor = actorResolver.current();
        List<MedicalRecord> rows = medicalRecordMapper.selectMetadataForAdmin();
        if (rows == null) {
            return outPut;
        }
        for (MedicalRecord row : rows) {
            JSONObject json = new JSONObject();
            json.put("recordId", row.getId());
            json.put("patientId", row.getPatientId());
            json.put("doctorId", row.getDoctorId());
            json.put("hospitalId", row.getHospitalId());
            json.put("departmentId", row.getDepartmentId());
            json.put("appointmentId", row.getAppointmentId());
            json.put("status", row.getStatus());
            json.put("versionNo", row.getVersionNo());
            json.put("contentHash", row.getContentHash());
            try {
                MedicalRecordEvidence ev = evidenceMapper.selectByRecordAndVersion(row.getId(), row.getVersionNo());
                if (ev != null) {
                    json.put("evidenceStatus", ev.getStatus());
                    json.put("txHash", ev.getTxHash());
                    json.put("blockNumber", ev.getBlockNumber());
                    json.put("evidenceTime", ev.getEvidenceTime());
                }
            } catch (Exception ignored) {
                // 元数据视图不因证据表异常整体失败
            }
            json.put("createTime", row.getCreatedAt() == null ? null : row.getCreatedAt().getTime());
            json.put("updateTime", row.getUpdatedAt() == null ? null : row.getUpdatedAt().getTime());
            outPut.add(json);
        }
        auditService.sensitiveView(actor.getMedicalRole(), actor.getRealName(), "medical-record-metadata");
        return outPut;
    }

    /**
     * 审计日志查询（T8，管理员）。
     *
     * <p>审计记录本身已经脱敏：actor 是「王*」这种形式，resource 只放业务 ID，
     * 不含病历正文 / 明文密码 / 验证码。这里再按动作、操作者、时间范围过滤并分页，
     * 让管理员在事故复盘时可以「按时间窗 + 按动作」拉出完整链路。
     */
    @Override
    public Map<String, Object> getAuditLogs(String action, String actor, Long from, Long to,
                                            Integer pageNum, Integer pageSize) {
        Map<String, Object> outPut = new HashMap<>();
        JSONObject denied = requireAdmin("审计日志查询");
        if (denied != null) {
            outPut.put("code", CODE_FORBIDDEN);
            outPut.put("msg", denied.getString("msg"));
            outPut.put("total", 0);
            outPut.put("rows", Collections.emptyList());
            return outPut;
        }
        int page = (pageNum == null || pageNum.intValue() < 1) ? 1 : pageNum.intValue();
        int size = (pageSize == null || pageSize.intValue() < 1) ? 20 : Math.min(pageSize.intValue(), 200);
        Date fromDate = from == null ? null : new Date(from.longValue());
        Date toDate = to == null ? null : new Date(to.longValue());

        int total = auditLogMapper.countLogs(action, actor, fromDate, toDate);
        List<MedicalAuditLog> rows = auditLogMapper.selectLogList(action, actor, fromDate, toDate,
                (page - 1) * size, size);
        List<JSONObject> items = new ArrayList<>();
        if (rows != null) {
            for (MedicalAuditLog row : rows) {
                JSONObject json = new JSONObject();
                json.put("id", row.getId());
                json.put("action", row.getAction());
                json.put("actor", row.getActor());
                json.put("role", row.getRole());
                json.put("resource", row.getResource());
                json.put("operation", row.getOperation());
                json.put("result", row.getResult());
                json.put("createTime", row.getCreatedAt() == null ? null : row.getCreatedAt().getTime());
                items.add(json);
            }
        }
        outPut.put("code", CODE_OK);
        outPut.put("total", total);
        outPut.put("pageNum", page);
        outPut.put("pageSize", size);
        outPut.put("rows", items);
        return outPut;
    }

    @Override
    public java.util.Map<String, Object> getMyAuditLogs(String action, Long from, Long to,
                                                        Integer pageNum, Integer pageSize) {
        MedicalActor actor = actorResolver.current();
        if (!MedicalAccessPolicy.ROLE_PATIENT.equals(actor.getMedicalRole())
                && !MedicalAccessPolicy.ROLE_DOCTOR.equals(actor.getMedicalRole())) {
            return getAuditLogs(action, null, from, to, pageNum, pageSize);
        }
        int safePageNum = (pageNum == null || pageNum < 1) ? 1 : pageNum;
        int safePageSize = (pageSize == null || pageSize < 1) ? 10 : Math.min(pageSize, 100);
        String actionFilter = StringUtils.isNotBlank(action) ? action.trim() : null;
        java.util.Date fromDate = from == null ? null : new java.util.Date(from.longValue());
        java.util.Date toDate = to == null ? null : new java.util.Date(to.longValue());
        // 拉宽取数后在内存做“本人相关”过滤，避免引入新 SQL/新表字段。
        List<MedicalAuditLog> rows = auditLogMapper.selectLogList(actionFilter, null, fromDate, toDate, 0, 500);
        java.util.Set<String> myRecordResources = new java.util.HashSet<>();
        java.util.Set<String> myAppointmentResources = new java.util.HashSet<>();
        if (actor.getSysUserId() != null) {
            List<MedicalRecord> myRecords = medicalRecordMapper.selectByPatientSysUserId(actor.getSysUserId());
            if (myRecords != null) {
                for (MedicalRecord r : myRecords) {
                    if (r != null && r.getId() != null) {
                        myRecordResources.add("record:" + r.getId());
                    }
                }
            }
            List<Appointments> myApts = appointmentsMapper.selectAppointmentsByPatientSysUserId(actor.getSysUserId());
            if (myApts != null) {
                for (Appointments a : myApts) {
                    if (a != null && a.getId() != null) {
                        myAppointmentResources.add("appointment:" + a.getId());
                    }
                }
            }
            List<MedicalRecord> doctorRecords = medicalRecordMapper.selectByDoctorSysUserId(actor.getSysUserId());
            if (doctorRecords != null) {
                for (MedicalRecord r : doctorRecords) {
                    if (r != null && r.getId() != null) {
                        myRecordResources.add("record:" + r.getId());
                    }
                }
            }
            List<Appointments> doctorApts = appointmentsMapper.selectAppointmentsByDoctorSysUserId(actor.getSysUserId());
            if (doctorApts != null) {
                for (Appointments a : doctorApts) {
                    if (a != null && a.getId() != null) {
                        myAppointmentResources.add("appointment:" + a.getId());
                    }
                }
            }
        }
        String myActor = auditService.maskName(actor.getRealName());
        List<java.util.Map<String, Object>> filtered = new java.util.ArrayList<>();
        for (MedicalAuditLog row : rows) {
            if (row == null) {
                continue;
            }
            boolean visible = false;
            if (myActor != null && myActor.equals(row.getActor())) {
                visible = true;
            }
            String resource = row.getResource();
            if (!visible && resource != null) {
                if ((myRecordResources.contains(resource) || myAppointmentResources.contains(resource))
                        && isPatientOrDoctorVisibleAction(row.getAction(), actor.getMedicalRole())) {
                    visible = true;
                }
                if (!visible && resource.startsWith("record:") && isPatientOrDoctorVisibleAction(row.getAction(), actor.getMedicalRole())) {
                    String recPart = resource;
                    int arrow = recPart.indexOf("->");
                    if (arrow > 0) {
                        recPart = recPart.substring(0, arrow);
                    }
                    if (myRecordResources.contains(recPart)) {
                        visible = true;
                    }
                }
            }
            if (visible && MedicalAccessPolicy.ROLE_DOCTOR.equals(actor.getMedicalRole())) {
                if (!MedicalAuditService.ACTION_AUTHORIZATION_CHANGE.equals(row.getAction())) {
                    visible = false;
                }
                if (!myActor.equals(row.getActor()) && !resourceVisibleToDoctor(resource, myRecordResources)) {
                    visible = false;
                }
            }
            if (visible && MedicalAccessPolicy.ROLE_PATIENT.equals(actor.getMedicalRole())) {
                if (!isPatientVisibleAction(row.getAction()) && !myActor.equals(row.getActor())) {
                    visible = false;
                }
            }
            if (!visible) {
                continue;
            }
            java.util.Map<String, Object> item = new java.util.LinkedHashMap<>();
            item.put("id", row.getId());
            item.put("action", row.getAction());
            item.put("actor", row.getActor());
            item.put("role", row.getRole());
            item.put("resource", row.getResource());
            item.put("operation", row.getOperation());
            item.put("result", row.getResult());
            item.put("createdAt", row.getCreatedAt());
            filtered.add(item);
        }
        int fromIndex = Math.min((safePageNum - 1) * safePageSize, filtered.size());
        int toIndex = Math.min(fromIndex + safePageSize, filtered.size());
        java.util.Map<String, Object> out = new java.util.HashMap<>();
        out.put("code", CODE_OK);
        out.put("total", filtered.size());
        out.put("rows", new java.util.ArrayList<>(filtered.subList(fromIndex, toIndex)));
        return out;
    }

    private boolean resourceVisibleToDoctor(String resource, java.util.Set<String> myRecordResources) {
        if (resource == null) {
            return false;
        }
        String recPart = resource;
        int arrow = recPart.indexOf("->");
        if (arrow > 0) {
            recPart = recPart.substring(0, arrow);
        }
        return myRecordResources.contains(recPart);
    }

    private boolean isPatientVisibleAction(String action) {
        return MedicalAuditService.ACTION_ACCESS_DENIED.equals(action)
                || MedicalAuditService.ACTION_SENSITIVE_VIEW.equals(action)
                || MedicalAuditService.ACTION_AUTHORIZATION_CHANGE.equals(action)
                || MedicalAuditService.ACTION_RECORD_WRITE.equals(action)
                || MedicalAuditService.ACTION_APPOINTMENT_STATUS.equals(action);
    }

    private boolean isPatientOrDoctorVisibleAction(String action, String role) {
        if (MedicalAccessPolicy.ROLE_DOCTOR.equals(role)) {
            return MedicalAuditService.ACTION_AUTHORIZATION_CHANGE.equals(action);
        }
        return isPatientVisibleAction(action);
    }

    /**
     * 运营汇总（T9，管理员）。
     *
     * <p>口径说明：<br>
     * - 存证成功率 = EVIDENCED / (EVIDENCED + FAILED)。FAILED 既不计入分子，也不稀释成
     *   「未完成」；PENDING 在分母之外，所以「刚提交还没上链」不会把成功率拉低。<br>
     * - 最近存证时间取 {@code MAX(evidence_time)}（epoch 秒），全部来自聚合查询，不加载病历正文。<br>
     * - 链探活失败只把 {@code available} 置 false，接口本身仍返回 200 与本地聚合结果。
     */
    @Override
    public Map<String, Object> getEvidenceSummary() {
        Map<String, Object> outPut = new HashMap<>();
        JSONObject denied = requireAdmin("运营汇总");
        if (denied != null) {
            outPut.put("code", CODE_FORBIDDEN);
            outPut.put("msg", denied.getString("msg"));
            outPut.put("available", false);
            return outPut;
        }

        int pending = evidenceMapper.countByStatus(MedicalRecordEvidence.STATUS_PENDING);
        int evidenced = evidenceMapper.countByStatus(MedicalRecordEvidence.STATUS_EVIDENCED);
        int failed = evidenceMapper.countByStatus(MedicalRecordEvidence.STATUS_FAILED);
        long total = (long) pending + evidenced + failed;

        Map<String, Object> evidence = new HashMap<>();
        evidence.put("pending", pending);
        evidence.put("evidenced", evidenced);
        evidence.put("failed", failed);
        evidence.put("total", total);
        int finished = evidenced + failed;
        double successRate = finished == 0 ? 0.0
                : Math.round(evidenced * 10000.0 / finished) / 100.0;
        evidence.put("successRate", successRate);
        evidence.put("latestEvidenceTime", evidenceMapper.selectLatestEvidenceTime());

        Map<String, Object> users = new HashMap<>();
        users.put("patient", profileMapper.countByMedicalRole(MedicalAccessPolicy.ROLE_PATIENT));
        users.put("doctor", profileMapper.countByMedicalRole(MedicalAccessPolicy.ROLE_DOCTOR));
        users.put("admin", profileMapper.countByMedicalRole(MedicalAccessPolicy.ROLE_ADMIN));

        Map<String, Object> appointmentStatus = new HashMap<>();
        appointmentStatus.put(Appointments.STATUS_SCHEDULED, appointmentsMapper.countByStatus(Appointments.STATUS_SCHEDULED));
        appointmentStatus.put(Appointments.STATUS_COMPLETED, appointmentsMapper.countByStatus(Appointments.STATUS_COMPLETED));
        appointmentStatus.put(Appointments.STATUS_CANCELLED, appointmentsMapper.countByStatus(Appointments.STATUS_CANCELLED));

        Map<String, Object> recordStatus = new HashMap<>();
        recordStatus.put(MedicalRecord.STATUS_DRAFT, medicalRecordMapper.countByStatus(MedicalRecord.STATUS_DRAFT));
        recordStatus.put(MedicalRecord.STATUS_COMPLETED, medicalRecordMapper.countByStatus(MedicalRecord.STATUS_COMPLETED));
        recordStatus.put(MedicalRecord.STATUS_SIGNED, medicalRecordMapper.countByStatus(MedicalRecord.STATUS_SIGNED));
        recordStatus.put(MedicalRecord.STATUS_EVIDENCED, medicalRecordMapper.countByStatus(MedicalRecord.STATUS_EVIDENCED));
        recordStatus.put(MedicalRecord.STATUS_VOID, medicalRecordMapper.countByStatus(MedicalRecord.STATUS_VOID));

        Map<String, Object> operations = new HashMap<>();
        operations.put("users", users);
        operations.put("appointmentStatus", appointmentStatus);
        operations.put("medicalRecordStatus", recordStatus);

        boolean available;
        try {
            client.getBlockNumber();
            available = true;
        } catch (Exception e) {
            available = false;
            log.warn("运营汇总链探活失败，降级 available=false: {}", e.getClass().getSimpleName());
        }

        outPut.put("code", CODE_OK);
        outPut.put("available", available);
        outPut.put("evidence", evidence);
        outPut.put("operations", operations);
        return outPut;
    }

    /** 病历查看权限（含显式授权），返回 null 表示有权查看 */
    private JSONObject recordViewDenied(MedicalRecord record) {
        MedicalActor actor = actorResolver.current();
        boolean authorized = record.getId() != null
                && authorizationMapper.selectActive(record.getId(), actor.getInfoId()) != null;
        if (MedicalAccessPolicy.canViewMedicalRecord(actor.getMedicalRole(), actor.getSysUserId(),
                record.getPatientSysUserId(), record.getDoctorSysUserId(), authorized)) {
            return null;
        }
        auditService.accessDenied(actor.getMedicalRole(), actor.getRealName(), "record:" + record.getId());
        JSONObject denied = new JSONObject();
        denied.put("code", CODE_FORBIDDEN);
        denied.put("msg", "无权查看该病历");
        return denied;
    }

    // ------------------------------------------------------------------
    // 统计 / 链元数据
    // ------------------------------------------------------------------

    @Override
    public Map<String, Object> getAll() {
        Map<String, Object> response = new HashMap<>();
        MedicalActor actor = actorResolver.current();
        int appointments;
        int records;
        if (MedicalAccessPolicy.ROLE_PATIENT.equals(actor.getMedicalRole())) {
            appointments = sizeOf(appointmentsMapper.selectAppointmentsByPatientSysUserId(actor.getSysUserId()));
            records = sizeOf(medicalRecordMapper.selectByPatientSysUserId(actor.getSysUserId()));
        } else if (MedicalAccessPolicy.ROLE_DOCTOR.equals(actor.getMedicalRole())) {
            appointments = sizeOf(appointmentsMapper.selectAppointmentsByDoctorSysUserId(actor.getSysUserId()));
            records = sizeOf(medicalRecordMapper.selectByDoctorSysUserId(actor.getSysUserId()));
        } else {
            // 管理员只看全局计数（元数据），不把病历正文加载进内存
            appointments = appointmentsMapper.countAll();
            records = medicalRecordMapper.countAll();
        }
        response.put("appointment", appointments);
        response.put("medicalRecord", records);
        return response;
    }

    private int sizeOf(List<?> list) {
        return list == null ? 0 : list.size();
    }

    @Override
    public ResponseEntity<Map<String, Object>> getImage(String imagePath) {
        // 历史上的文件读取接口没有任何校验与实现，T1 直接下线，避免成为任意文件读取入口
        return ResponseEntity.notFound().build();
    }

    @Override
    public Map<String, Object> getBlockchainInfo() {
        Map<String, Object> response = new HashMap<>();
        try {
            BigInteger latestBlockNumber = client.getBlockNumber().getBlockNumber();
            BcosBlock block = client.getBlockByNumber(latestBlockNumber, true);
            List<BcosBlock.TransactionResult> transactions = block.getBlock().getTransactions();
            if (transactions != null && !transactions.isEmpty()) {
                BcosBlock.TransactionResult transactionResult = transactions.get(transactions.size() - 1);
                if (transactionResult instanceof BcosBlock.TransactionObject) {
                    // 仅用于日志排障，不回传给前端
                    log.debug("latest tx: {}", ((BcosBlock.TransactionObject) transactionResult).getHash());
                }
            }
            TotalTransactionCount totalTransactionCount = client.getTotalTransactionCount();
            String hexString = totalTransactionCount.getTotalTransactionCount().getTxSum();
            hexString = hexString.startsWith("0x") ? hexString.substring(2) : hexString;
            response.put("blockNumber", latestBlockNumber);
            response.put("transactionCount", Integer.parseInt(hexString, 16));
            response.put("available", true);
        } catch (Exception e) {
            log.warn("链上元数据不可用: {}", e.getMessage());
            response.put("blockNumber", 0);
            response.put("transactionCount", 0);
            response.put("available", false);
        }
        return response;
    }

    @Override
    public JSONObject isCompleteMedicalRecord(BigInteger recordId) {
        JSONObject outPut = new JSONObject();
        MedicalRecord existing = medicalRecordMapper.selectMedicalRecordById(recordId.longValue());
        JSONObject denied = requireMedicalRecordWrite(existing);
        if (denied != null) {
            return denied;
        }
        try {
            MedicalPlatform medicalPlatform = MedicalPlatform.load(contractAddress, client, cryptoKeyPair);
            outPut.put("code", CODE_OK);
            outPut.put("data", medicalPlatform.iscompleteMedicalRecord(recordId));
        } catch (Exception e) {
            outPut.put("code", CODE_BAD_REQUEST);
            outPut.put("msg", "链上服务不可用");
        }
        return outPut;
    }

    @Override
    public JSONObject isCompletedAppointment(BigInteger appointmentId) {
        JSONObject outPut = new JSONObject();
        Appointments existing = appointmentsMapper.selectAppointmentById(appointmentId.longValue());
        JSONObject denied = requireAppointmentAccess(existing, "查看预约");
        if (denied != null) {
            return denied;
        }
        try {
            MedicalPlatform medicalPlatform = MedicalPlatform.load(contractAddress, client, cryptoKeyPair);
            outPut.put("code", CODE_OK);
            outPut.put("data", medicalPlatform.isCompletedApoointment(appointmentId));
        } catch (Exception e) {
            outPut.put("code", CODE_BAD_REQUEST);
            outPut.put("msg", "链上服务不可用");
        }
        return outPut;
    }

    private JSONObject badRequest(String msg) {
        JSONObject out = new JSONObject();
        out.put("code", CODE_BAD_REQUEST);
        out.put("msg", msg);
        return out;
    }

    private String resolveTemplateVersionForWrite(String templateVersion) {
        String trimmed = MedicalRecordHasher.trimToNull(templateVersion);
        return trimmed == null ? MedicalRecord.TEMPLATE_OUTPATIENT_V1 : trimmed;
    }

    private JSONObject normalizeDiagnosesForDraft(MedicalRecord record) {
        try {
            normalizeRecordDiagnosesInPlace(record);
            return null;
        } catch (IllegalArgumentException ex) {
            return badRequest(ex.getMessage());
        }
    }

    private void normalizeRecordDiagnosesInPlace(MedicalRecord record) {
        if (record == null || record.getDiagnoses() == null) {
            return;
        }
        if (record.getDiagnoses().size() > MedicalRecord.MAX_DIAGNOSES) {
            throw new IllegalArgumentException("\u8bca\u65ad\u6700\u591a " + MedicalRecord.MAX_DIAGNOSES + " \u6761");
        }
        java.util.List<com.ruoyi.system.domain.MedicalRecordDiagnosis> normalized =
                new java.util.ArrayList<com.ruoyi.system.domain.MedicalRecordDiagnosis>(record.getDiagnoses().size());
        for (int i = 0; i < record.getDiagnoses().size(); i++) {
            com.ruoyi.system.domain.MedicalRecordDiagnosis item = record.getDiagnoses().get(i);
            if (item == null) {
                throw new IllegalArgumentException("\u8bca\u65ad\u9879\u4e0d\u80fd\u4e3a\u7a7a");
            }
            com.ruoyi.system.domain.MedicalRecordDiagnosis n = new com.ruoyi.system.domain.MedicalRecordDiagnosis();
            n.setDiagnosisName(MedicalRecordHasher.trimToNull(item.getDiagnosisName()));
            n.setDiagnosisCode(MedicalRecordHasher.trimToNull(item.getDiagnosisCode()));
            n.setPrimary(item.getPrimary() != null && item.getPrimary().booleanValue());
            normalized.add(n);
        }
        record.setDiagnoses(normalized);
    }

    private JSONObject validateDiagnosesForFinalize(MedicalRecord record) {
        java.util.List<com.ruoyi.system.domain.MedicalRecordDiagnosis> diagnoses = record.getDiagnoses();
        if (diagnoses == null || diagnoses.isEmpty()) {
            return badRequest("\u5b8c\u6210/\u7b7e\u7f72\u524d\u81f3\u5c11\u586b\u5199 1 \u6761\u8bca\u65ad\uff0c\u4e14\u5fc5\u987b\u6709\u4e14\u4ec5\u6709 1 \u6761\u4e3b\u8981\u8bca\u65ad");
        }
        if (diagnoses.size() > MedicalRecord.MAX_DIAGNOSES) {
            return badRequest("\u8bca\u65ad\u6700\u591a " + MedicalRecord.MAX_DIAGNOSES + " \u6761");
        }
        int primaryCount = 0;
        for (int i = 0; i < diagnoses.size(); i++) {
            com.ruoyi.system.domain.MedicalRecordDiagnosis item = diagnoses.get(i);
            if (item == null) {
                return badRequest("\u8bca\u65ad\u9879\u4e0d\u80fd\u4e3a\u7a7a");
            }
            String name = MedicalRecordHasher.trimToNull(item.getDiagnosisName());
            if (name == null) {
                return badRequest("\u8bca\u65ad\u540d\u79f0\u4e0d\u80fd\u4e3a\u7a7a");
            }
            if (item.getPrimary() != null && item.getPrimary().booleanValue()) {
                primaryCount++;
            }
        }
        if (primaryCount != 1) {
            return badRequest("\u5b8c\u6210/\u7b7e\u7f72\u524d\u5fc5\u987b\u6709\u4e14\u4ec5\u6709 1 \u6761\u4e3b\u8981\u8bca\u65ad");
        }
        return null;
    }
}
